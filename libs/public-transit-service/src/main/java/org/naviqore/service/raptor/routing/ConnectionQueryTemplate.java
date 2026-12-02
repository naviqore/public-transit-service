package org.naviqore.service.raptor.routing;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.naviqore.raptor.RaptorAlgorithm;
import org.naviqore.service.Connection;
import org.naviqore.service.LegType;
import org.naviqore.service.TimeType;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.exception.ConnectionRoutingException;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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

    // how often a query at a time is searched at most for connections within the maximum travel duration, and how far
    // from its time: a query without the limit finds no connection of a later day than the next either
    private static final int MAXIMUM_SEARCHES = 10;
    private static final long MAXIMUM_SEARCH_SHIFT = Duration.ofDays(1).toSeconds();

    protected final OffsetDateTime time;
    protected final TimeType timeType;
    protected final ConnectionQueryConfig queryConfig;
    protected final RoutingQueryUtils utils;

    protected final S source;
    protected final T target;

    private final boolean allowSourceTransfers;
    private final boolean allowTargetTransfers;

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
     * Routes the connections in the direction of the search and assembles them, without those that take longer than
     * the maximum travel duration.
     * <p>
     * A query at a time finds the earliest arrival (the latest departure, for an arrival query) for each number of
     * rides, so a connection that takes too long hides a shorter one that leaves later (arrives earlier). A connection
     * within the limit arrives no earlier than the one that takes too long, so it leaves no earlier than that arrival
     * less the limit (arrives no later than that departure plus the limit): the query is searched again from that
     * time, as long as a search finds a connection that takes too long, {@value #MAXIMUM_SEARCHES} times at most and
     * no later than a day after the time of the query (no earlier than a day before it). A time window needs no
     * further search: its range query finds the latest departure for every arrival in it.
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
        OffsetDateTime searchTime = time;
        int search = 1;
        while (true) {
            // query connection from raptor
            List<org.naviqore.raptor.Connection> connections;
            try {
                connections = utils.routeConnections(sourceStops, targetStops, timeType, queryConfig,
                        allowSourceTransfers, allowTargetTransfers);
            } catch (RaptorAlgorithm.InvalidStopException e) {
                log.debug("{}: {}", e.getClass().getSimpleName(), e.getMessage());
                return handleInvalidStopException(e, source, target);
            } catch (IllegalArgumentException e) {
                throw new ConnectionRoutingException(e);
            }

            // assemble connection results
            OffsetDateTime nextSearchTime = null;
            for (org.naviqore.raptor.Connection raptorConnection : connections) {

                Connection serviceConnection = switch (timeType) {
                    case ARRIVAL -> postprocessArrivalConnection(source, raptorConnection, target);
                    case DEPARTURE -> postprocessDepartureConnection(source, raptorConnection, target);
                };

                if (utils.isBelowMaximumTravelTime(serviceConnection, queryConfig)) {
                    result.add(serviceConnection);
                    continue;
                }

                int limit = queryConfig.getMaximumTravelDuration();
                OffsetDateTime withinLimit = forward ? serviceConnection.getArrivalTime()
                        .minusSeconds(limit) : serviceConnection.getDepartureTime().plusSeconds(limit);
                if (nextSearchTime == null || (forward ? withinLimit.isBefore(nextSearchTime) : withinLimit.isAfter(
                        nextSearchTime))) {
                    nextSearchTime = withinLimit;
                }
            }

            if (nextSearchTime == null || queryConfig.getTimeWindowDuration() > 0 || search == MAXIMUM_SEARCHES) {
                break;
            }
            // in whole seconds, as the router searches, and no further than a connection within the limit may leave
            long seconds = (forward ? Duration.between(searchTime, nextSearchTime) : Duration.between(nextSearchTime,
                    searchTime)).toSeconds();
            long shift = forward ? seconds : -seconds;
            long shiftFromQuery = Duration.between(time, searchTime).toSeconds() + shift;
            if (seconds <= 0 || Math.abs(shiftFromQuery) > MAXIMUM_SEARCH_SHIFT) {
                break;
            }
            Map<String, OffsetDateTime> shiftedSourceStops = HashMap.newHashMap(sourceStops.size());
            sourceStops.forEach((stopId, stopTime) -> shiftedSourceStops.put(stopId, stopTime.plusSeconds(shift)));
            sourceStops = shiftedSourceStops;
            searchTime = searchTime.plusSeconds(shift);
            search++;
        }

        return search == 1 ? result : withoutBeaten(result, forward);
    }

    /**
     * Keeps the connections of several searches that no other one beats: a later search finds a connection again, or
     * one that arrives no earlier (leaves no later, for an arrival query) with no fewer rides than one found before.
     * Of two that are equal in both, the shorter one stays.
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
        int byDeparture = connection.getDepartureTime().compareTo(other.getDepartureTime());
        int byArrival = other.getArrivalTime().compareTo(connection.getArrivalTime());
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

    private List<Connection> sortConnectionsBasedOnTimeType(List<Connection> connections) {
        return switch (timeType) {
            case DEPARTURE -> connections.stream().sorted(Comparator.comparing(Connection::getDepartureTime)).toList();
            case ARRIVAL ->
                    connections.stream().sorted(Comparator.comparing(Connection::getArrivalTime).reversed()).toList();
        };
    }

}
