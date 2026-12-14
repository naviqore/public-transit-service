package org.naviqore.service.raptor.routing;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.naviqore.raptor.QueryConfig;
import org.naviqore.raptor.RaptorAlgorithm;
import org.naviqore.service.*;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.service.raptor.TypeMapper;
import org.naviqore.service.raptor.convert.RealtimeTrips;
import org.naviqore.service.raptor.convert.TravelModeIndex;
import org.naviqore.service.walk.WalkCalculator;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.utils.spatial.GeoCoordinate;
import org.naviqore.utils.spatial.index.KDTree;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Utility class for preparing and composing results of templated connection and isoline queries.
 * <p>
 * Constant components (service configuration, schedule, walk calculator, RAPTOR router and the realtime trips it runs)
 * are provided via the constructor. This class should be instantiated once per router.
 */
@Slf4j
@RequiredArgsConstructor
class RoutingQueryUtils {

    private final ServiceConfig serviceConfig;
    private final Timetable schedule;
    private final KDTree<org.naviqore.timetable.model.Stop> spatialStopIndex;
    private final WalkCalculator walkCalculator;
    private final RaptorAlgorithm raptor;
    private final RealtimeTrips realtimeTrips;
    private final TravelModeIndex travelModeIndex;

    /**
     * Gets the time a connection leaves its origin as routed: as expected where its first ride has a realtime update,
     * else as scheduled. A query compares and limits its connections by it.
     */
    static OffsetDateTime getRoutedDepartureTime(Connection connection) {
        return connection.getExpectedDepartureTime().orElse(connection.getDepartureTime());
    }

    /**
     * Gets the time a connection reaches its destination as routed: as expected where its last ride has a realtime
     * update, else as scheduled. A query compares and limits its connections by it.
     */
    static OffsetDateTime getRoutedArrivalTime(Connection connection) {
        return connection.getExpectedArrivalTime().orElse(connection.getArrivalTime());
    }

    private static QueryConfig prepareRaptorQueryConfig(ConnectionQueryConfig queryConfig,
                                                        TravelModeIndex travelModeIndex, boolean allowSourceTransfer,
                                                        boolean allowTargetTransfer) {
        return TypeMapper.map(queryConfig, travelModeIndex)
                .toBuilder()
                .allowSourceTransfer(allowSourceTransfer)
                .allowTargetTransfer(allowTargetTransfer)
                .build();
    }

    /**
     * Sets the maximum travel duration as the cut-off of a range query of the router, which ends each of its passes
     * that long after the pass starts. A pass starts when its connections leave the origin, so a connection within the
     * limit, first and last mile included, reaches every stop before its pass is cut off; the service still filters by
     * the whole travel time. A query at a time is not cut off: its cut-off would count the wait for the first ride.
     */
    private static QueryConfig cutOffAtMaximumTravelDuration(QueryConfig config, ConnectionQueryConfig queryConfig) {
        // the router takes no cut-off of no time at all, which the filter of the service is left with
        if (queryConfig.getMaximumTravelDuration() <= 0) {
            return config;
        }

        return config.toBuilder().maximumTravelDuration(queryConfig.getMaximumTravelDuration()).build();
    }

    /**
     * Routes connections in the direction of the search: from the source stops at their times to the target stops,
     * backward in time for an arrival query. Without a time window, a query of RAPTOR, whose travel times are optimized
     * if the service is configured to (see {@link TravelTimeOptimizer}); with one, a range query, which reports the
     * latest departures (earliest arrivals) in the window anyway.
     */
    List<org.naviqore.raptor.Connection> routeConnections(Map<String, OffsetDateTime> sourceStops,
                                                          Map<String, Integer> targetStops, TimeType timeType,
                                                          ConnectionQueryConfig queryConfig,
                                                          boolean allowSourceTransfer, boolean allowTargetTransfer) {
        QueryConfig config = prepareRaptorQueryConfig(queryConfig, travelModeIndex, allowSourceTransfer,
                allowTargetTransfer);
        org.naviqore.raptor.TimeType raptorTimeType = TypeMapper.mapToRaptor(timeType);
        if (queryConfig.getTimeWindowDuration() > 0) {
            return raptor.connectionRangeQuery(sourceStops, targetStops, raptorTimeType,
                    Duration.ofSeconds(queryConfig.getTimeWindowDuration()),
                    cutOffAtMaximumTravelDuration(config, queryConfig));
        }

        List<org.naviqore.raptor.Connection> connections = raptor.connectionQuery(sourceStops, targetStops,
                raptorTimeType, config);
        if (!serviceConfig.isOptimizeTravelTime()) {
            return connections;
        }

        return new TravelTimeOptimizer(raptor, sourceStops, targetStops, raptorTimeType, config).optimize(connections);
    }

    /**
     * Routes isolines: the earliest arrival (latest departure) at each stop, or with a time window, the shortest travel
     * time among the connections leaving (arriving) in the window.
     */
    Map<String, org.naviqore.raptor.Connection> routeIsolines(Map<String, OffsetDateTime> sourceStops,
                                                              TimeType timeType, ConnectionQueryConfig queryConfig,
                                                              boolean allowSourceTransfer) {
        // allow target transfers does not work for isolines since no targets are defined
        QueryConfig config = prepareRaptorQueryConfig(queryConfig, travelModeIndex, allowSourceTransfer, true);
        org.naviqore.raptor.TimeType raptorTimeType = TypeMapper.mapToRaptor(timeType);
        if (queryConfig.getTimeWindowDuration() > 0) {
            return raptor.isolineRangeQuery(sourceStops, raptorTimeType,
                    Duration.ofSeconds(queryConfig.getTimeWindowDuration()),
                    cutOffAtMaximumTravelDuration(config, queryConfig));
        }

        return raptor.isolineQuery(sourceStops, raptorTimeType, config);
    }

    Map<String, OffsetDateTime> getStopsWithWalkTimeFromLocation(GeoCoordinate location, OffsetDateTime startTime,
                                                                 TimeType timeType, ConnectionQueryConfig queryConfig) {
        Map<String, Integer> stopsWithWalkTime = getStopsWithWalkTimeFromLocation(location, queryConfig);
        return stopsWithWalkTime.entrySet()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey,
                        entry -> timeType == TimeType.DEPARTURE ? startTime.plusSeconds(
                                entry.getValue()) : startTime.minusSeconds(entry.getValue())));
    }

    Map<String, Integer> getStopsWithWalkTimeFromLocation(GeoCoordinate location, ConnectionQueryConfig queryConfig) {
        List<org.naviqore.timetable.model.Stop> nearestStops = new ArrayList<>(
                spatialStopIndex.rangeSearch(location, serviceConfig.getWalkSearchRadius()));

        if (nearestStops.isEmpty()) {
            nearestStops.add(spatialStopIndex.nearestNeighbor(location));
        }

        Map<String, Integer> stopsWithWalkTime = new HashMap<>();
        for (org.naviqore.timetable.model.Stop stop : nearestStops) {
            int walkDuration = walkCalculator.calculateWalk(location, stop.getCoordinate()).duration();
            if (walkDuration <= queryConfig.getMaximumWalkDuration()) {
                // add access and egress time to the walk duration to account for the time between location and vehicle at stop
                stopsWithWalkTime.put(stop.getId(), walkDuration + serviceConfig.getTransferDurationAccessEgress());
            }
        }

        return stopsWithWalkTime;
    }

    Stop getStopById(String stopId) {
        return TypeMapper.map(Objects.requireNonNull(schedule.getStops().get(stopId)));
    }

    Map<String, OffsetDateTime> getAllChildStopsFromStop(Stop stop, OffsetDateTime time) {
        List<? extends org.naviqore.timetable.model.Stop> stops = schedule.getStopWithChildren(stop.getId());
        Map<String, OffsetDateTime> stopWithDateTime = new HashMap<>();
        for (org.naviqore.timetable.model.Stop scheduleStop : stops) {
            stopWithDateTime.put(scheduleStop.getId(), time);
        }

        return stopWithDateTime;
    }

    Map<String, Integer> getAllChildStopsFromStop(Stop stop) {
        List<? extends org.naviqore.timetable.model.Stop> stops = schedule.getStopWithChildren(stop.getId());
        Map<String, Integer> stopsWithWalkTime = new HashMap<>();
        for (org.naviqore.timetable.model.Stop scheduleStop : stops) {
            stopsWithWalkTime.put(scheduleStop.getId(), 0);
        }

        return stopsWithWalkTime;
    }

    /**
     * The first mile from a location to the first stop of a connection, before it leaves the stop at the given time.
     * Its walk takes the access time at the stop, as the other walks at either end of a connection do.
     */
    Mile createFirstWalk(GeoCoordinate source, String firstStopId, OffsetDateTime departureTime) {
        org.naviqore.timetable.model.Stop firstStop = Objects.requireNonNull(schedule.getStops().get(firstStopId));
        WalkCalculator.Walk firstWalk = walkCalculator.calculateWalk(source, firstStop.getCoordinate());
        int duration = firstWalk.duration() + serviceConfig.getTransferDurationAccessEgress();

        Walk walk = null;
        if (shouldCreateWalk(firstWalk)) {
            walk = TypeMapper.createWalk(firstWalk.distance(), duration, WalkType.FIRST_MILE,
                    departureTime.minusSeconds(duration), departureTime, source, firstStop.getCoordinate(),
                    TypeMapper.map(firstStop));
        }

        return new Mile(walk, duration);
    }

    /**
     * The first mile from a stop without departures to the first stop of a connection, before it leaves the stop at the
     * given time. A connection that leaves the stop itself or a child of it has none: the stop has departures after
     * all, see {@link ConnectionGeoToGeo}.
     */
    Mile createFirstWalkTransfer(Stop sourceStop, String firstStopId, OffsetDateTime departureTime) {
        if (isStopOrChild(sourceStop, firstStopId)) {
            return Mile.NONE;
        }

        org.naviqore.timetable.model.Stop firstStop = Objects.requireNonNull(schedule.getStops().get(firstStopId));
        WalkCalculator.Walk firstWalkTransfer = walkCalculator.calculateWalk(sourceStop.getCoordinate(),
                firstStop.getCoordinate());
        int duration = firstWalkTransfer.duration() + serviceConfig.getTransferDurationAccessEgress();

        Transfer transfer = null;
        if (shouldCreateWalk(firstWalkTransfer)) {
            transfer = TypeMapper.createTransfer(firstWalkTransfer.distance(), duration,
                    departureTime.minusSeconds(duration), departureTime, sourceStop, TypeMapper.map(firstStop));
        }

        return new Mile(transfer, duration);
    }

    /**
     * The last mile from the last stop of a connection, reached at the given time, to a location.
     */
    Mile createLastWalk(GeoCoordinate target, String lastStopId, OffsetDateTime arrivalTime) {
        org.naviqore.timetable.model.Stop lastStop = Objects.requireNonNull(schedule.getStops().get(lastStopId));
        WalkCalculator.Walk lastWalk = walkCalculator.calculateWalk(target, lastStop.getCoordinate());
        int duration = lastWalk.duration() + serviceConfig.getTransferDurationAccessEgress();

        Walk walk = null;
        if (shouldCreateWalk(lastWalk)) {
            walk = TypeMapper.createWalk(lastWalk.distance(), duration, WalkType.LAST_MILE, arrivalTime,
                    arrivalTime.plusSeconds(duration), lastStop.getCoordinate(), target, TypeMapper.map(lastStop));
        }

        return new Mile(walk, duration);
    }

    /**
     * The last mile from the last stop of a connection, reached at the given time, to a stop without arrivals. A
     * connection that reaches the stop itself or a child of it has none: the stop has arrivals after all, see
     * {@link ConnectionGeoToGeo}.
     */
    Mile createLastWalkTransfer(Stop target, String lastStopId, OffsetDateTime arrivalTime) {
        if (isStopOrChild(target, lastStopId)) {
            return Mile.NONE;
        }

        org.naviqore.timetable.model.Stop lastStop = Objects.requireNonNull(schedule.getStops().get(lastStopId));
        WalkCalculator.Walk lastWalkTransfer = walkCalculator.calculateWalk(target.getCoordinate(),
                lastStop.getCoordinate());
        int duration = lastWalkTransfer.duration() + serviceConfig.getTransferDurationAccessEgress();

        Transfer transfer = null;
        if (shouldCreateWalk(lastWalkTransfer)) {
            transfer = TypeMapper.createTransfer(lastWalkTransfer.distance(), duration, arrivalTime,
                    arrivalTime.plusSeconds(duration), TypeMapper.map(lastStop), target);
        }

        return new Mile(transfer, duration);
    }

    private boolean isStopOrChild(Stop stop, String stopId) {
        return schedule.getStopWithChildren(stop.getId()).stream().anyMatch(child -> child.getId().equals(stopId));
    }

    // a walk is a leg of its own only if it is longer than the walk duration minimum, without the access or egress
    // time; so a walk of no time, from a location to itself, never is
    private boolean shouldCreateWalk(WalkCalculator.Walk walk) {
        return walk.duration() > serviceConfig.getWalkDurationMinimum();
    }

    /**
     * Composes a connection that leaves the origin before its first mile and reaches the destination after its last
     * mile, whether or not they are legs of their own, so that its routed times are those its window applies to. With
     * the realtime update, its rides take the update of their trips, else none.
     *
     * @param trips the trips mapped for the query, which its connections share.
     */
    Connection composeConnection(Mile firstMile, org.naviqore.raptor.Connection connection, Mile lastMile,
                                 ConnectionQueryConfig queryConfig, TypeMapper.Trips trips) {
        boolean realtime = queryConfig.getRealtimeMode() == RealtimeMode.REALTIME;
        return TypeMapper.map(connection, firstMile.leg(), lastMile.leg(),
                connection.getDepartureTime().minusSeconds(firstMile.duration()),
                connection.getArrivalTime().plusSeconds(lastMile.duration()), schedule,
                realtime ? realtimeTrips : RealtimeTrips.NONE, trips);
    }

    // the router does not count the first and last mile, so the connections are filtered by their whole travel time
    boolean isBelowMaximumTravelTime(Connection serviceConnection, ConnectionQueryConfig queryConfig) {
        return Duration.between(getRoutedDepartureTime(serviceConnection), getRoutedArrivalTime(serviceConnection))
                .toSeconds() <= queryConfig.getMaximumTravelDuration();
    }

    /**
     * The way between a location and the first or last stop of a connection: its leg, unless too short to be one, and
     * its duration with the access or egress time, which the connection takes either way.
     *
     * @param leg      the walk or transfer, or null if left out.
     * @param duration the duration in seconds.
     */
    record Mile(@Nullable Leg leg, int duration) {

        static final Mile NONE = new Mile(null, 0);
    }
}
