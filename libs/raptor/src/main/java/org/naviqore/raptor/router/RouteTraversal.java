package org.naviqore.raptor.router;

/**
 * Memory optimized itinerant data structure for efficient route traversal
 * <p>
 * The scan of a route reads where its route stops start and then each of them, stop by stop. So these are arrays of
 * their own, which the scan reads without following a reference to an object for every route and every route stop.
 * <p>
 * With a realtime layer, the realtime routes are among the routes of the router (see {@link RealtimeLayer}): their stop
 * times are in an array of their own, so that the layer does not copy those of the router.
 *
 * @param stopTimes         the stop times of the routes of the router.
 * @param routes            routes
 * @param firstRouteStops   for each route, where its route stops start in {@code routeStops}, and at the end their
 *                          number: those of route {@code r} are {@code firstRouteStops[r]} to
 *                          {@code firstRouteStops[r + 1]}.
 * @param routeStops        the index of the stop of each route stop, one route after the other, each route's in the
 *                          order it passes them.
 * @param boardingAllowed   whether passengers can board the trips of the route at each route stop.
 * @param alightingAllowed  whether passengers can alight from the trips of the route at each route stop.
 * @param realtimeRoutes    with a realtime layer, whether each route is a realtime route; else empty.
 * @param realtimeStopTimes the stop times of the realtime routes.
 */
record RouteTraversal(int[] stopTimes, Route[] routes, int[] firstRouteStops, int[] routeStops,
                      boolean[] boardingAllowed, boolean[] alightingAllowed, boolean[] realtimeRoutes,
                      int[] realtimeStopTimes) {

    private static final boolean[] NO_REALTIME_ROUTES = new boolean[0];
    private static final int[] NO_STOP_TIMES = new int[0];

    /**
     * The routes of a router, without realtime routes.
     */
    RouteTraversal(int[] stopTimes, Route[] routes, int[] firstRouteStops, int[] routeStops, boolean[] boardingAllowed,
                   boolean[] alightingAllowed) {
        this(stopTimes, routes, firstRouteStops, routeStops, boardingAllowed, alightingAllowed, NO_REALTIME_ROUTES,
                NO_STOP_TIMES);
    }

    /**
     * Gets the number of stops of a route.
     */
    int numberOfStops(int routeIdx) {
        return firstRouteStops[routeIdx + 1] - firstRouteStops[routeIdx];
    }

    /**
     * Gets the stop times a route's {@link Route#firstStopTimeIdx()} points into: those of the router, or of the
     * realtime routes.
     */
    int[] stopTimes(int routeIdx) {
        return routeIdx < realtimeRoutes.length && realtimeRoutes[routeIdx] ? realtimeStopTimes : stopTimes;
    }
}
