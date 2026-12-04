package org.naviqore.service.raptor.routing;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.naviqore.raptor.RaptorAlgorithm;
import org.naviqore.service.Connection;
import org.naviqore.service.LegType;
import org.naviqore.service.TimeType;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.exception.ConnectionRoutingException;
import org.naviqore.service.raptor.TypeMapper;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.naviqore.service.raptor.routing.RoutingQueryUtils.getRoutedArrivalTime;
import static org.naviqore.service.raptor.routing.RoutingQueryUtils.getRoutedDepartureTime;

/**
 * Template for executing a connection query between a source and a target location, encapsulating common logic and
 * providing entry points for customization.
 *
 * @param <S> Type of the source location.
 * @param <T> Type of the target location.
 */
@RequiredArgsConstructor
@Slf4j
abstract class ConnectionQueryTemplate<S, T> {

    // how far from its time a query at a time is searched on for connections within the maximum travel duration: over
    // the cycles of a regular timetable, at a price that a query pays unasked, since a limit that no connection meets
    // takes all of it. A time window searches as far as the query asks for.
    private static final long MAXIMUM_SEARCH_SHIFT = Duration.ofHours(2).toSeconds();
    // how many times it is searched at a time before the rest is searched as time windows, see process(): enough to
    // get through the two hours where a connection takes too long every few minutes, as from a main station, where a
    // time window takes most
    private static final int MAXIMUM_SEARCHES = 20;

    protected final OffsetDateTime time;
    protected final TimeType timeType;
    protected final ConnectionQueryConfig queryConfig;
    protected final RoutingQueryUtils utils;

    protected final S source;
    protected final T target;

    private final boolean allowSourceTransfers;
    private final boolean allowTargetTransfers;

    /**
     * The trips the connections of this query ride, mapped once each instead of once per ride.
     */
    private final TypeMapper.Trips trips = new TypeMapper.Trips();

    /**
     * Keeps the connections of several searches that no other one beats: a later search finds a connection again, or
     * one that arrives no earlier (leaves no later, for an arrival query) with no fewer rides than one found before. Of
     * two that are equal in both, the shorter one stays.
     */
    private static List<Connection> withoutBeaten(List<Connection> connections, boolean forward) {
        List<Connection> kept = new ArrayList<>(connections.size());
        for (int i = 0; i < connections.size(); i++) {
            Connection connection = connections.get(i);
            boolean beaten = false;
            for (int j = 0; j < connections.size() && !beaten; j++) {
                beaten = j != i && beats(connections.get(j), connection, forward, j < i);
            }
            if (!beaten) {
                kept.add(connection);
            }
        }

        return kept;
    }

    private static boolean beats(Connection connection, Connection other, boolean forward, boolean first) {
        // the time at the target of the search, then the time at its source: positive if the connection is better
        int byDeparture = getRoutedDepartureTime(connection).compareTo(getRoutedDepartureTime(other));
        int byArrival = getRoutedArrivalTime(other).compareTo(getRoutedArrivalTime(connection));
        int atTarget = forward ? byArrival : byDeparture;
        int atSource = forward ? byDeparture : byArrival;
        int rides = Long.compare(rides(other), rides(connection));
        if (atTarget < 0 || rides < 0) {
            return false;
        }

        return atTarget > 0 || rides > 0 || atSource > 0 || (atSource == 0 && first);
    }

    private static long rides(Connection connection) {
        return connection.getLegs().stream().filter(leg -> leg.getLegType() == LegType.PUBLIC_TRANSIT).count();
    }

    /**
     * Sorts connections of the router by their times at the target of the search, the best first: the earliest arrival,
     * or for an arrival query the latest departure.
     */
    private static List<org.naviqore.raptor.Connection> inOrderOfTimeAtTarget(
            List<org.naviqore.raptor.Connection> connections, boolean forward) {
        Comparator<org.naviqore.raptor.Connection> byArrival = Comparator.comparing(
                org.naviqore.raptor.Connection::getArrivalTime);
        Comparator<org.naviqore.raptor.Connection> byDeparture = Comparator.comparing(
                org.naviqore.raptor.Connection::getDepartureTime);
        return connections.stream().sorted(forward ? byArrival : byDeparture.reversed()).toList();
    }

    /**
     * Whether a connection of the router is beaten by one of the given connections, whatever its first and last mile:
     * by one with no more rides that reaches the destination before it reaches its last stop (leaves the origin after
     * it leaves its first stop, for an arrival query).
     */
    private static boolean isBeatenAtItsStop(org.naviqore.raptor.Connection raptorConnection,
                                             List<Connection> connections, boolean forward) {
        int rides = raptorConnection.getRouteLegs().size();
        for (Connection connection : connections) {
            boolean sooner = forward ? getRoutedArrivalTime(connection).isBefore(
                    raptorConnection.getArrivalTime()) : getRoutedDepartureTime(connection).isAfter(
                    raptorConnection.getDepartureTime());
            if (sooner && rides(connection) <= rides) {
                return true;
            }
        }

        return false;
    }

    /**
     * Whether a search for connections within the limit is settled: it has reached the time at which a connection with
     * the fewest rides arrives (leaves, for an arrival query). A connection leaving after that time arrives after it,
     * and has no fewer rides, so that connection beats it.
     *
     * @param searchedTo the last time at which the connections searched so far leave (arrive).
     */
    private static boolean isSettled(List<Connection> connections, long fewestRides, OffsetDateTime searchedTo,
                                     boolean forward) {
        for (Connection connection : connections) {
            boolean reached = forward ? !getRoutedArrivalTime(connection).isAfter(searchedTo) : !getRoutedDepartureTime(
                    connection).isBefore(searchedTo);
            if (reached && rides(connection) <= fewestRides) {
                return true;
            }
        }

        return false;
    }

    protected abstract Map<String, OffsetDateTime> prepareSourceStops(S source);

    protected abstract Map<String, Integer> prepareTargetStops(T target);

    /**
     * Handle case when there are no departures from or to requested stops.
     * <p>
     * Note: Strategy could be to try walking to other stops first.
     */
    protected abstract List<Connection> handleInvalidStopException(RaptorAlgorithm.InvalidStopException exception,
                                                                   S source,
                                                                   T target) throws ConnectionRoutingException;

    protected abstract Connection postprocessDepartureConnection(S source, org.naviqore.raptor.Connection connection,
                                                                 T target);

    protected abstract Connection postprocessArrivalConnection(S source, org.naviqore.raptor.Connection connection,
                                                               T target);

    protected abstract ConnectionQueryTemplate<T, S> swap(S source, T target);

    /**
     * Executes the routing query: at its time, or with a time window, over the window, in one range query of the router
     * that finds all connections leaving (arriving, for an arrival query) in it.
     * <p>
     * For ARRIVAL queries, the source and target are swapped to route backward in time.
     * <p>
     * Warning: Do not call this method outside the routing facade, use the process method directly instead. Otherwise,
     * swapping could occur twice.
     */
    List<Connection> run() throws ConnectionRoutingException {
        List<Connection> connections = switch (timeType) {
            case DEPARTURE -> process();
            case ARRIVAL -> swap(source, target).process();
        };

        return sortConnectionsBasedOnTimeType(connections);
    }

    /**
     * Routes the connections in the direction of the search and assembles them, without those that take longer than the
     * maximum travel duration.
     * <p>
     * A query at a time finds the earliest arrival (the latest departure, for an arrival query) for each number of
     * rides, so a connection that takes too long hides a shorter one that leaves later (arrives earlier). A connection
     * within the limit arrives no earlier than the one that takes too long, so it leaves no earlier than that arrival
     * less the limit (arrives no later than that departure plus the limit): the query is searched again from that time,
     * as long as a search finds a connection that takes too long, up to two hours after the time of the query (before
     * it). Where few connections run, each search skips the time in which none within the limit can leave. Where the
     * searches get on slowly, since one connection after the other takes a little too long, the rest of the two hours
     * is searched as time windows after {@value #MAXIMUM_SEARCHES} of them, see {@link #searchOverTimeWindows}. A query
     * with a time window needs no further search: its range query finds the latest departure for every arrival in it.
     * <p>
     * So for every connection within the limit that leaves in the two hours after the time of the query, the query
     * reports that connection or one that beats it: one that arrives no later with no more rides, which may leave after
     * the two hours. It reports none only if none leaves in them.
     */
    List<Connection> process() throws ConnectionRoutingException {
        Map<String, OffsetDateTime> sourceStops = prepareSourceStops(source);
        Map<String, Integer> targetStops = prepareTargetStops(target);

        // no source stop or target stop is within walkable distance, and therefore no connections are available
        if (sourceStops.isEmpty() || targetStops.isEmpty()) {
            return List.of();
        }

        boolean forward = timeType == TimeType.DEPARTURE;
        List<Connection> result = new ArrayList<>();
        // how far from the time of the query the current search is, in seconds
        long searchShift = 0;
        int search = 1;
        boolean searchedOn = false;
        while (true) {
            // query connection from raptor
            List<org.naviqore.raptor.Connection> connections;
            try {
                connections = utils.routeConnections(shift(sourceStops, searchShift), targetStops, timeType,
                        queryConfig, allowSourceTransfers, allowTargetTransfers);
            } catch (RaptorAlgorithm.InvalidStopException e) {
                log.debug("{}: {}", e.getClass().getSimpleName(), e.getMessage());
                return handleInvalidStopException(e, source, target);
            } catch (IllegalArgumentException e) {
                throw new ConnectionRoutingException(e);
            }

            // assemble connection results
            OffsetDateTime withinLimitFrom = null;
            long fewestRides = Long.MAX_VALUE;
            for (org.naviqore.raptor.Connection raptorConnection : connections) {
                Connection serviceConnection = postprocess(raptorConnection);
                long rides = rides(serviceConnection);
                if (utils.isBelowMaximumTravelTime(serviceConnection, queryConfig)) {
                    result.add(serviceConnection);
                    fewestRides = Math.min(fewestRides, rides);
                    continue;
                }

                int limit = queryConfig.getMaximumTravelDuration();
                OffsetDateTime withinLimit = forward ? getRoutedArrivalTime(serviceConnection).minusSeconds(
                        limit) : getRoutedDepartureTime(serviceConnection).plusSeconds(limit);
                boolean sooner = withinLimitFrom == null || (forward ? withinLimit.isBefore(
                        withinLimitFrom) : withinLimit.isAfter(withinLimitFrom));
                if (sooner) {
                    withinLimitFrom = withinLimit;
                }
                // a walk takes as long whenever it leaves, so with one that takes too long, no connection within the
                // limit has fewer rides than one: the walk may hide a ride that arrives later
                fewestRides = Math.min(fewestRides, Math.max(rides, 1));
            }

            if (withinLimitFrom == null || queryConfig.getTimeWindowDuration() > 0) {
                break;
            }
            // between the whole seconds of the two times, which the router searches from: a fraction of a second of
            // the time of the query would else bring the next search to the second of this one
            long secondsFromQuery = withinLimitFrom.toEpochSecond() - time.toEpochSecond();
            long nextSearchShift = forward ? secondsFromQuery : -secondsFromQuery;
            if (nextSearchShift <= searchShift || nextSearchShift > MAXIMUM_SEARCH_SHIFT) {
                break;
            }
            searchedOn = true;
            if (search == MAXIMUM_SEARCHES) {
                searchOverTimeWindows(sourceStops, targetStops, nextSearchShift, result, fewestRides);
                break;
            }
            searchShift = nextSearchShift;
            search++;
        }

        // a search finds a connection of the search before it again, or one that a connection of another search beats
        return searchedOn ? withoutBeaten(result, forward) : result;
    }

    /**
     * Searches a query at a time on for connections within the maximum travel duration, to two hours after the time of
     * the query (before it, for an arrival query): as time windows, whose range query finds the latest departure for
     * every arrival in a window, so that no connection hides a shorter one. The router cuts every pass of a range query
     * off at the limit, so the search reaches no further than a connection within the limit does, however many
     * connections take a little too long.
     * <p>
     * The windows follow one another, each twice as long as the one before, and the search ends once it is settled, see
     * {@link #isSettled}. Of the connections of a window, the query at a time wants the best for each number of rides,
     * so in the order of their times at the target of the search, a connection is only assembled if none found before
     * beats it already at the stop it ends at.
     * <p>
     * A window leaves out a connection that one leaving after it beats, which the next window reports. After the last
     * window, a search at a time does: it finds the best connections that leave after the two hours.
     *
     * @param searchShift how far from the time of the query to search on from, in seconds: no connection within the
     *                    limit leaves before (arrives after).
     * @param found       the connections within the limit found so far, to which those of the windows are added.
     * @param fewestRides the fewest rides a connection within the limit can have: those of the connection with the
     *                    fewest that the last search found, or one if that is a walk that takes too long.
     */
    private void searchOverTimeWindows(Map<String, OffsetDateTime> sourceStops, Map<String, Integer> targetStops,
                                       long searchShift, List<Connection> found,
                                       long fewestRides) throws ConnectionRoutingException {
        boolean forward = timeType == TimeType.DEPARTURE;
        // the router searches from the whole second of a time
        OffsetDateTime timeInSeconds = time.truncatedTo(ChronoUnit.SECONDS);
        // as long as the limit at first, and a second at least, so that the search gets on
        long timeWindow = Math.max(1, queryConfig.getMaximumTravelDuration());
        while (searchShift <= MAXIMUM_SEARCH_SHIFT) {
            timeWindow = Math.min(timeWindow, MAXIMUM_SEARCH_SHIFT - searchShift + 1);
            ConnectionQueryConfig windowConfig = queryConfig.toBuilder().timeWindowDuration((int) timeWindow).build();
            addWithinLimit(route(shift(sourceStops, searchShift), targetStops, windowConfig), found);

            searchShift += timeWindow;
            OffsetDateTime searchedTo = timeInSeconds.plusSeconds(forward ? searchShift - 1 : 1 - searchShift);
            if (isSettled(found, fewestRides, searchedTo, forward)) {
                return;
            }
            timeWindow *= 2;
        }

        addWithinLimit(route(shift(sourceStops, searchShift), targetStops, queryConfig), found);
    }

    private List<org.naviqore.raptor.Connection> route(Map<String, OffsetDateTime> sourceStops,
                                                       Map<String, Integer> targetStops,
                                                       ConnectionQueryConfig config) throws ConnectionRoutingException {
        try {
            return utils.routeConnections(sourceStops, targetStops, timeType, config, allowSourceTransfers,
                    allowTargetTransfers);
        } catch (IllegalArgumentException e) {
            throw new ConnectionRoutingException(e);
        }
    }

    /**
     * Assembles the connections of the router that are within the maximum travel duration and adds them to those found:
     * in the order of their times at the target of the search, and only if none found before beats a connection already
     * at the stop it ends at.
     */
    private void addWithinLimit(List<org.naviqore.raptor.Connection> connections, List<Connection> found) {
        boolean forward = timeType == TimeType.DEPARTURE;
        for (org.naviqore.raptor.Connection raptorConnection : inOrderOfTimeAtTarget(connections, forward)) {
            if (isBeatenAtItsStop(raptorConnection, found, forward)) {
                continue;
            }
            Connection serviceConnection = postprocess(raptorConnection);
            if (utils.isBelowMaximumTravelTime(serviceConnection, queryConfig)) {
                found.add(serviceConnection);
            }
        }
    }

    /**
     * Shifts the times at the source stops from the time of the query in the direction of the search.
     */
    private Map<String, OffsetDateTime> shift(Map<String, OffsetDateTime> sourceStops, long searchShift) {
        if (searchShift == 0) {
            return sourceStops;
        }

        long seconds = timeType == TimeType.DEPARTURE ? searchShift : -searchShift;
        Map<String, OffsetDateTime> shifted = HashMap.newHashMap(sourceStops.size());
        sourceStops.forEach((stopId, stopTime) -> shifted.put(stopId, stopTime.plusSeconds(seconds)));
        return shifted;
    }

    /**
     * Composes a connection of this query from a connection of the router and its first and last mile.
     */
    protected Connection compose(RoutingQueryUtils.Mile firstMile, org.naviqore.raptor.Connection connection,
                                 RoutingQueryUtils.Mile lastMile) {
        return utils.composeConnection(firstMile, connection, lastMile, queryConfig, trips);
    }

    private Connection postprocess(org.naviqore.raptor.Connection raptorConnection) {
        return switch (timeType) {
            case ARRIVAL -> postprocessArrivalConnection(source, raptorConnection, target);
            case DEPARTURE -> postprocessDepartureConnection(source, raptorConnection, target);
        };
    }

    private List<Connection> sortConnectionsBasedOnTimeType(List<Connection> connections) {
        return switch (timeType) {
            case DEPARTURE -> connections.stream()
                    .sorted(Comparator.comparing(RoutingQueryUtils::getRoutedDepartureTime))
                    .toList();
            case ARRIVAL -> connections.stream()
                    .sorted(Comparator.comparing(RoutingQueryUtils::getRoutedArrivalTime).reversed())
                    .toList();
        };
    }

}
