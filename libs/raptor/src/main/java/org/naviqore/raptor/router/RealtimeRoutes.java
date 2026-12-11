package org.naviqore.raptor.router;

import org.jspecify.annotations.Nullable;
import org.naviqore.raptor.QueryConfig;
import org.naviqore.raptor.TravelMode;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

/**
 * The routes of a realtime layer, the routes of the router and the realtime routes among them, and the scheduled trips
 * the layer switches off (see {@link RealtimeLayer}). A realtime route holds realtime trips of one route of the router,
 * each of which runs a scheduled trip of that route on a service day in its place.
 *
 * @param routeIndices       for each route of the router, its index among the routes of the layer.
 * @param routes             for each realtime route, its index among the routes of the layer.
 * @param scheduledRoutes    for each realtime route, the index among the routes of the layer of the route of the router
 *                           each of its trips runs a trip of in its place.
 * @param scheduledPositions for each realtime route, the position of the scheduled trip of each of its trips on that
 *                           route.
 * @param serviceDays        for each realtime route, the service day of each of its trips, the one day it runs.
 * @param travelModes        for each realtime route, the travel mode of each of its trips.
 * @param flags              for each realtime route, whether each of its trips is wheelchair accessible and allows
 *                           bikes, see {@link #WHEELCHAIR_ACCESSIBLE} and {@link #BIKE_ALLOWED}.
 * @param switchedOff        per service day, the scheduled trips that do not run, by the id of their route as positions
 *                           in its trip mask.
 * @param realtimeDays       the service days with a realtime trip.
 */
record RealtimeRoutes(int[] routeIndices, int[] routes, int[][] scheduledRoutes, int[][] scheduledPositions,
                      LocalDate[][] serviceDays, TravelMode[][] travelModes, byte[][] flags,
                      Map<LocalDate, Map<String, int[]>> switchedOff, Set<LocalDate> realtimeDays) {

    static final byte WHEELCHAIR_ACCESSIBLE = 1;
    static final byte BIKE_ALLOWED = 2;

    /**
     * Gets the number of realtime routes.
     */
    int numberOfRoutes() {
        return routes.length;
    }

    /**
     * Whether the layer changes the trips that run on a date: switches trips off, or runs realtime trips.
     */
    boolean changes(LocalDate date) {
        return switchedOff.containsKey(date) || realtimeDays.contains(date);
    }

    /**
     * The scheduled trips that do not run on a service day, see {@link #switchedOff}, or null if all run.
     */
    @Nullable Map<String, int[]> switchedOff(LocalDate serviceDay) {
        return switchedOff.get(serviceDay);
    }

    /**
     * Whether a trip of a realtime route runs on a date for a query config: on its service day, if the config lets a
     * search ride it by its travel mode, wheelchair accessibility and bikes, as the trip mask of a day lets it ride a
     * scheduled trip.
     *
     * @param route the number of the realtime route, from 0 on.
     * @param trip  the position of the trip on the realtime route.
     */
    boolean runs(int route, int trip, LocalDate date, QueryConfig queryConfig) {
        if (!serviceDays[route][trip].equals(date)) {
            return false;
        }
        if (queryConfig.needsTravelModeFiltering() && !queryConfig.getTravelModes()
                .contains(travelModes[route][trip])) {
            return false;
        }
        int wheelchair = queryConfig.isWheelchairAccessible() ? WHEELCHAIR_ACCESSIBLE : 0;
        int required = wheelchair | (queryConfig.isBikeAllowed() ? BIKE_ALLOWED : 0);
        return (flags[route][trip] & required) == required;
    }
}
