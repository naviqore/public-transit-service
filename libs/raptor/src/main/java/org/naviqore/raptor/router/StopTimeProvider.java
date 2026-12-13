package org.naviqore.raptor.router;

import org.jspecify.annotations.Nullable;
import org.naviqore.raptor.QueryConfig;
import org.naviqore.utils.cache.EvictionCache;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Provider of the stop times of the trips running on a date.
 * <p>
 * This provider uses the {@link RaptorTripMaskProvider} to find the trips running on a date and keeps their stop times,
 * see {@link DayStopTimes}. All stop times are converted to UTC seconds relative to the service date, and the stop
 * times of a date are cached. Since routes may span multiple time zones and daylight saving time (DST) can change
 * offsets, the cache key includes a DST fingerprint: a deterministic string of all unique route zone offsets at local
 * noon. This ensures that UTC-adjusted stop times remain correct even when DST changes occur or multiple zones are
 * involved.
 * <p>
 * A realtime layer has a provider of its own, whose routes are those of the router and the realtime routes (see
 * {@link RealtimeLayer}): on a date the layer changes, the trips of the date are those of the trip mask but the
 * scheduled trips the layer switches off, and the realtime trips of the date; on another date, those of the router. The
 * layer caches its stop times, so that they go when it goes, which the next realtime update replaces.
 */
class StopTimeProvider {

    /**
     * The cache for the stop times. The stop times of a date are mapped to its services, because multiple dates may
     * have the same services, and to the date where the realtime layer changes it, see {@link StopTimesKey}.
     */
    private final EvictionCache<StopTimesKey, DayStopTimes> stopTimeCache;

    private final RaptorData data;
    private final RaptorTripMaskProvider tripMaskProvider;

    /**
     * The time zones of all routes, each once: their offsets on a date are part of the date's cache key, which every
     * query computes for each day it scans.
     */
    private final ZoneId[] routeZones;

    /**
     * The earliest stop time of all trips, in seconds from the start of their service day, see {@link #earliestTime}.
     */
    private final int earliestStopTime;

    // with a realtime layer: its realtime routes, and the provider of the router, whose stop times a date the layer
    // does not change takes; else null
    private final @Nullable RealtimeRoutes realtimeRoutes;
    private final @Nullable StopTimeProvider scheduled;

    StopTimeProvider(RaptorData data, RaptorTripMaskProvider tripMaskProvider, int cacheSize,
                     EvictionCache.Strategy cacheStrategy) {
        this(data, tripMaskProvider, cacheSize, cacheStrategy, null, null);
    }

    /**
     * The provider of a realtime layer.
     *
     * @param data           the data of the layer.
     * @param scheduled      the provider of the router.
     * @param realtimeRoutes the realtime routes of the layer.
     */
    StopTimeProvider(RaptorData data, StopTimeProvider scheduled, RealtimeRoutes realtimeRoutes, int cacheSize,
                     EvictionCache.Strategy cacheStrategy) {
        this(data, scheduled.tripMaskProvider, cacheSize, cacheStrategy, realtimeRoutes, scheduled);
    }

    private StopTimeProvider(RaptorData data, RaptorTripMaskProvider tripMaskProvider, int cacheSize,
                             EvictionCache.Strategy cacheStrategy, @Nullable RealtimeRoutes realtimeRoutes,
                             @Nullable StopTimeProvider scheduled) {
        this.data = data;
        this.tripMaskProvider = tripMaskProvider;
        this.stopTimeCache = new EvictionCache<>(cacheSize, cacheStrategy);
        this.routeZones = Arrays.stream(data.getRouteTraversal().routes())
                .map(Route::zoneId)
                .distinct()
                .toArray(ZoneId[]::new);
        this.earliestStopTime = earliestStopTime(data.getRouteTraversal());
        this.realtimeRoutes = realtimeRoutes;
        this.scheduled = scheduled;
    }

    private static int earliestStopTime(RouteTraversal routeTraversal) {
        Route[] routes = routeTraversal.routes();
        int earliest = Integer.MAX_VALUE;
        for (int routeIdx = 0; routeIdx < routes.length; routeIdx++) {
            // the times of a trip do not decrease along it, so its arrival at the first stop is its earliest; the stop
            // times of the trips of a route follow its earliest and latest stop time
            int[] stopTimes = routeTraversal.stopTimes(routeIdx);
            int tripStopTimes = 2 * routeTraversal.numberOfStops(routeIdx);
            int firstArrivalIdx = routes[routeIdx].firstStopTimeIdx() + 2;
            for (int tripOffset = 0; tripOffset < routes[routeIdx].numberOfTrips(); tripOffset++) {
                earliest = Math.min(earliest, stopTimes[firstArrivalIdx + tripOffset * tripStopTimes]);
            }
        }
        return earliest;
    }

    /**
     * Switches trips off in the trip mask of a day: the masks of their routes are copied, the others shared.
     */
    private static RaptorTripMaskProvider.DayTripMask switchOff(RaptorTripMaskProvider.DayTripMask mask,
                                                                Map<String, int[]> switchedOff) {
        Map<String, RaptorTripMaskProvider.RouteTripMask> tripMask = new HashMap<>(mask.tripMask());
        switchedOff.forEach((routeId, positions) -> {
            RaptorTripMaskProvider.RouteTripMask routeMask = tripMask.get(routeId);
            if (routeMask == null) {
                return;
            }
            boolean[] running = routeMask.routeTripMask().clone();
            for (int position : positions) {
                running[position] = false;
            }
            tripMask.put(routeId, new RaptorTripMaskProvider.RouteTripMask(running));
        });

        return new RaptorTripMaskProvider.DayTripMask(mask.serviceId(), mask.date(), tripMask);
    }

    /**
     * Finds the trips of the realtime routes that run on a date, and counts them in the running trips of their routes.
     *
     * @return for each realtime route, whether each of its trips runs.
     */
    private static boolean[][] runningRealtimeTrips(RealtimeRoutes realtimeRoutes, LocalDate date,
                                                    QueryConfig queryConfig, int[] runningTrips) {
        boolean[][] running = new boolean[realtimeRoutes.numberOfRoutes()][];
        for (int route = 0; route < running.length; route++) {
            running[route] = new boolean[realtimeRoutes.tripServiceDays()[route].length];
            for (int trip = 0; trip < running[route].length; trip++) {
                if (realtimeRoutes.runs(route, trip, date, queryConfig)) {
                    running[route][trip] = true;
                    runningTrips[realtimeRoutes.routes()[route]]++;
                }
            }
        }
        return running;
    }

    /**
     * Gets the stop times of the trips running on a date, built from the trip mask the {@link RaptorTripMaskProvider}
     * provides for it, or retrieved from the cache.
     *
     * @param date        the date.
     * @param queryConfig the query config, which the trip mask depends on.
     * @return the stop times of the date.
     */
    DayStopTimes getStopTimesForDate(LocalDate date, QueryConfig queryConfig) {
        String services = getCacheKeyForStopTimes(date, queryConfig);
        if (realtimeRoutes == null || scheduled == null) {
            return stopTimeCache.computeIfAbsent(new StopTimesKey(services, null),
                    () -> createStopTimesForDate(date, queryConfig));
        }

        // the layer changes trips by date, so a day it changes does not share its stop times with days with the same
        // services; the other days have those of the router, which they share as in the router
        if (realtimeRoutes.changes(date)) {
            return stopTimeCache.computeIfAbsent(new StopTimesKey(services, date),
                    () -> createStopTimesForDate(date, queryConfig));
        }
        StopTimeProvider router = scheduled;
        return stopTimeCache.computeIfAbsent(new StopTimesKey(services, null),
                () -> withRealtimeRoutes(router.getStopTimesForDate(date, queryConfig)));
    }

    /**
     * The earliest time a trip of a date can run, in UTC seconds relative to the date: the earliest stop time of all
     * trips, counted from the start of the date's service day, twelve hours before its noon, in the time zone where it
     * starts first. Unlike the stop times of the date, it takes no trip mask to tell.
     *
     * @param date the date.
     * @return the earliest time, or {@link Integer#MAX_VALUE} if there are no trips.
     */
    int earliestTime(LocalDate date) {
        if (earliestStopTime == Integer.MAX_VALUE) {
            return Integer.MAX_VALUE;
        }
        int serviceDayStart = Integer.MAX_VALUE;
        for (ZoneId zoneId : routeZones) {
            serviceDayStart = Math.min(serviceDayStart, DateTimeConverter.getLocalToUtcOffset(date, zoneId));
        }
        return serviceDayStart + earliestStopTime;
    }

    /**
     * Computes a cache key for stop times that is DST-safe for multiple zones. It holds the service id of the date for
     * the query config, see {@link RaptorTripMaskProvider#getServiceIdForDate(LocalDate)}, and the filters of the query
     * config.
     */
    private String getCacheKeyForStopTimes(LocalDate date, QueryConfig queryConfig) {
        String serviceId = tripMaskProvider.getServiceIdForDate(date);

        // offsets of all unique route zones at local noon
        String dstFingerprint = Arrays.stream(routeZones)
                .map(zoneId -> DateTimeConverter.getLocalToUtcOffset(date, zoneId))
                .distinct()
                .sorted()
                .map(String::valueOf)
                .reduce((a, b) -> a + "," + b)
                .orElse("");

        // compose key
        return serviceId + "|" + dstFingerprint + "|" + queryConfig.isWheelchairAccessible() + "|" + queryConfig.isBikeAllowed() + "|" + queryConfig.getTravelModes();
    }

    /**
     * Creates the stop times of the trips running on a date: the trips are counted route by route first, which places
     * every route's in the day, and then copied there. With a realtime layer, the scheduled trips it switches off on
     * the date do not run, and the realtime trips of the date do.
     */
    private DayStopTimes createStopTimesForDate(LocalDate date, QueryConfig queryConfig) {
        RaptorTripMaskProvider.DayTripMask mask = tripMaskProvider.getDayTripMask(date, queryConfig);
        Map<String, int[]> switchedOff = realtimeRoutes == null ? null : realtimeRoutes.switchedOff(date);
        if (switchedOff != null) {
            mask = switchOff(mask, switchedOff);
        }
        RouteTraversal routeTraversal = data.getRouteTraversal();
        Route[] routes = routeTraversal.routes();

        int[] runningTrips = new int[routes.length];
        forEachRouteTripMask(mask, (routeIdx, tripMask, firstTripOfRoute) -> {
            for (int tripOffset = 0; tripOffset < routes[routeIdx].numberOfTrips(); tripOffset++) {
                if (tripMask[firstTripOfRoute + tripOffset]) {
                    runningTrips[routeIdx]++;
                }
            }
        });
        boolean[][] realtimeRunning = realtimeRoutes == null ? null : runningRealtimeTrips(realtimeRoutes, date,
                queryConfig, runningTrips);

        int[] routeTrips = new int[routes.length + 1];
        int[] routeStopTimes = new int[routes.length];
        int numberOfStopTimes = 0;
        for (int routeIdx = 0; routeIdx < routes.length; routeIdx++) {
            routeTrips[routeIdx + 1] = routeTrips[routeIdx] + runningTrips[routeIdx];
            routeStopTimes[routeIdx] = numberOfStopTimes;
            numberOfStopTimes += runningTrips[routeIdx] * 2 * routeTraversal.numberOfStops(routeIdx);
        }

        int[] stopTimes = new int[numberOfStopTimes];
        int[] tripPositions = new int[routeTrips[routes.length]];
        forEachRouteTripMask(mask,
                (routeIdx, tripMask, firstTripOfRoute) -> copyRunningTrips(routeIdx, date, stopTimes, routeStopTimes,
                        routeTrips, tripPositions, tripOffset -> tripMask[firstTripOfRoute + tripOffset]));
        if (realtimeRoutes != null && realtimeRunning != null) {
            for (int route = 0; route < realtimeRunning.length; route++) {
                boolean[] running = realtimeRunning[route];
                copyRunningTrips(realtimeRoutes.routes()[route], date, stopTimes, routeStopTimes, routeTrips,
                        tripPositions, tripOffset -> running[tripOffset]);
            }
        }

        // the trips of a route keep their order at every stop, so its first trip arrives first and its last leaves last
        int[] routeEarliest = new int[routes.length];
        int[] routeLatest = new int[routes.length];
        int earliest = RaptorTripMaskProvider.RouteTripMask.NO_TRIP;
        int latest = RaptorTripMaskProvider.RouteTripMask.NO_TRIP;
        for (int routeIdx = 0; routeIdx < routes.length; routeIdx++) {
            if (runningTrips[routeIdx] == 0) {
                routeEarliest[routeIdx] = RaptorTripMaskProvider.RouteTripMask.NO_TRIP;
                routeLatest[routeIdx] = RaptorTripMaskProvider.RouteTripMask.NO_TRIP;
                continue;
            }
            int tripStopTimes = 2 * routeTraversal.numberOfStops(routeIdx);
            int routeStopTimesEnd = routeStopTimes[routeIdx] + runningTrips[routeIdx] * tripStopTimes;
            routeEarliest[routeIdx] = stopTimes[routeStopTimes[routeIdx]];
            routeLatest[routeIdx] = stopTimes[routeStopTimesEnd - 1];
            if (earliest == RaptorTripMaskProvider.RouteTripMask.NO_TRIP || routeEarliest[routeIdx] < earliest) {
                earliest = routeEarliest[routeIdx];
            }
            if (latest == RaptorTripMaskProvider.RouteTripMask.NO_TRIP || routeLatest[routeIdx] > latest) {
                latest = routeLatest[routeIdx];
            }
        }

        int[] stopRouteIdx = new int[data.getStopContext().stops().length + 1];
        int[] stopRoutes = getRunningStopRoutes(runningTrips, stopRouteIdx);

        return new DayStopTimes(stopTimes, routeStopTimes, routeTrips, tripPositions, routeEarliest, routeLatest,
                earliest, latest, stopRoutes, stopRouteIdx);
    }

    /**
     * Copies the stop times of the running trips of a route to the stop times of a date, in UTC.
     */
    private void copyRunningTrips(int routeIdx, LocalDate date, int[] stopTimes, int[] routeStopTimes, int[] routeTrips,
                                  int[] tripPositions, TripFilter running) {
        RouteTraversal routeTraversal = data.getRouteTraversal();
        Route route = routeTraversal.routes()[routeIdx];
        int[] timetableStopTimes = routeTraversal.stopTimes(routeIdx);
        int tripStopTimes = 2 * routeTraversal.numberOfStops(routeIdx);
        int utcOffset = DateTimeConverter.getLocalToUtcOffset(date, route.zoneId());
        int trip = routeTrips[routeIdx];
        int stopTimeIdx = routeStopTimes[routeIdx];
        for (int tripOffset = 0; tripOffset < route.numberOfTrips(); tripOffset++) {
            if (!running.test(tripOffset)) {
                continue;
            }
            // the stop times of all trips follow the earliest and latest stop time of their route
            int timetableStopTimeIdx = route.firstStopTimeIdx() + 2 + tripOffset * tripStopTimes;
            for (int i = 0; i < tripStopTimes; i++) {
                stopTimes[stopTimeIdx + i] = timetableStopTimes[timetableStopTimeIdx + i] + utcOffset;
            }
            tripPositions[trip++] = tripOffset;
            stopTimeIdx += tripStopTimes;
        }
    }

    /**
     * Gives the stop times of the router on a date the realtime layer does not change to the routes of the layer, in
     * their order: its realtime routes run no trip that day. The stop times of the trips are those of the router.
     */
    private DayStopTimes withRealtimeRoutes(DayStopTimes day) {
        int numberOfRoutes = data.getRouteTraversal().routes().length;
        int numberOfScheduledRoutes = day.routeStopTimes().length;
        // without realtime routes, the layer has the stops and routes of the router
        if (numberOfRoutes == numberOfScheduledRoutes) {
            return day;
        }

        int[] routeIndices = Objects.requireNonNull(realtimeRoutes).routeIndices();
        int[] routeStopTimes = new int[numberOfRoutes];
        Arrays.fill(routeStopTimes, day.stopTimes().length);
        int[] runningTrips = new int[numberOfRoutes];
        int[] routeEarliest = new int[numberOfRoutes];
        Arrays.fill(routeEarliest, RaptorTripMaskProvider.RouteTripMask.NO_TRIP);
        int[] routeLatest = new int[numberOfRoutes];
        Arrays.fill(routeLatest, RaptorTripMaskProvider.RouteTripMask.NO_TRIP);
        for (int routeIdx = 0; routeIdx < numberOfScheduledRoutes; routeIdx++) {
            int layerRouteIdx = routeIndices[routeIdx];
            routeStopTimes[layerRouteIdx] = day.routeStopTimes()[routeIdx];
            runningTrips[layerRouteIdx] = day.numberOfTrips(routeIdx);
            routeEarliest[layerRouteIdx] = day.routeEarliest()[routeIdx];
            routeLatest[layerRouteIdx] = day.routeLatest()[routeIdx];
        }
        int[] routeTrips = new int[numberOfRoutes + 1];
        for (int routeIdx = 0; routeIdx < numberOfRoutes; routeIdx++) {
            routeTrips[routeIdx + 1] = routeTrips[routeIdx] + runningTrips[routeIdx];
        }
        int[] tripPositions = new int[day.tripPositions().length];
        for (int routeIdx = 0; routeIdx < numberOfScheduledRoutes; routeIdx++) {
            System.arraycopy(day.tripPositions(), day.routeTrips()[routeIdx], tripPositions,
                    routeTrips[routeIndices[routeIdx]], day.numberOfTrips(routeIdx));
        }

        // the stops of the layer have slots of their own
        int[] stopRouteIdx = new int[data.getStopContext().stops().length + 1];
        int[] stopRoutes = getRunningStopRoutes(runningTrips, stopRouteIdx);

        return new DayStopTimes(day.stopTimes(), routeStopTimes, routeTrips, tripPositions, routeEarliest, routeLatest,
                day.earliest(), day.latest(), stopRoutes, stopRouteIdx);
    }

    /**
     * Gets the routes at each stop that run on a day, see {@link DayStopTimes}.
     *
     * @param runningTrips the number of trips of each route that run on the day.
     * @param stopRouteIdx set to where the running routes of each stop start, and at the end to their number.
     * @return the running routes, one stop after the other.
     */
    private int[] getRunningStopRoutes(int[] runningTrips, int[] stopRouteIdx) {
        Stop[] stops = data.getStopContext().stops();
        int[] stopRoutes = data.getStopContext().stopRoutes();

        // a slot of the trip transfers has the routes of its stop, so there may be more than the stop routes
        int[] runningStopRoutes = new int[Arrays.stream(stops).mapToInt(Stop::numberOfRoutes).sum()];
        int numberOfRunning = 0;
        for (int stopIdx = 0; stopIdx < stops.length; stopIdx++) {
            stopRouteIdx[stopIdx] = numberOfRunning;
            int endIdx = stops[stopIdx].stopRouteIdx() + stops[stopIdx].numberOfRoutes();
            for (int i = stops[stopIdx].stopRouteIdx(); i < endIdx; i++) {
                if (runningTrips[stopRoutes[i]] > 0) {
                    runningStopRoutes[numberOfRunning++] = stopRoutes[i];
                }
            }
        }
        stopRouteIdx[stops.length] = numberOfRunning;

        return Arrays.copyOf(runningStopRoutes, numberOfRunning);
    }

    /**
     * Calls an action for each RAPTOR route with the trip mask of the route it belongs to: the trips of a route are
     * those of its RAPTOR routes, one RAPTOR route after the other. The realtime routes of a layer have no trip mask.
     */
    private void forEachRouteTripMask(RaptorTripMaskProvider.DayTripMask mask, RouteTripMaskAction action) {
        for (Map.Entry<String, RaptorTripMaskProvider.RouteTripMask> entry : mask.tripMask().entrySet()) {
            boolean[] tripMask = entry.getValue().routeTripMask();
            int firstTripOfRoute = 0;
            for (int routeIdx : Objects.requireNonNull(data.getLookup().routes().get(entry.getKey()))) {
                action.accept(routeIdx, tripMask, firstTripOfRoute);
                firstTripOfRoute += data.getRouteTraversal().routes()[routeIdx].numberOfTrips();
            }
        }
    }

    @FunctionalInterface
    private interface RouteTripMaskAction {

        /**
         * @param routeIdx         the index of the RAPTOR route.
         * @param tripMask         the trip mask of the route the RAPTOR route belongs to.
         * @param firstTripOfRoute the position of the first trip of the RAPTOR route in the trip mask.
         */
        void accept(int routeIdx, boolean[] tripMask, int firstTripOfRoute);
    }

    @FunctionalInterface
    private interface TripFilter {

        /**
         * Whether the trip at a position of its RAPTOR route runs.
         */
        boolean test(int tripOffset);
    }

    /**
     * The key of the stop times of a date in the cache: the services of the date with the filters of the query config,
     * which days with the same services share, and the date itself where the realtime layer changes it. The date is a
     * component of its own, as a service id may hold anything, also a date.
     */
    private record StopTimesKey(String services, @Nullable LocalDate changedDate) {
    }
}
