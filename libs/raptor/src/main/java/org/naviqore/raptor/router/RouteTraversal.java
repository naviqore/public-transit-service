package org.naviqore.raptor.router;

/**
 * Memory optimized itinerant data structure for efficient route traversal
 * <p>
 * The scan of a route reads where its route stops start and then each of them, stop by stop. So these are arrays of
 * their own, which the scan reads without following a reference to an object for every route and every route stop.
 *
 * @param stopTimes        stop times
 * @param routes           routes
 * @param firstRouteStops  for each route, where its route stops start in {@code routeStops}, and at the end their
 *                         number: those of route {@code r} are {@code firstRouteStops[r]} to
 *                         {@code firstRouteStops[r + 1]}.
 * @param routeStops       the index of the stop of each route stop, one route after the other, each route's in the
 *                         order it passes them.
 * @param boardingAllowed  whether passengers can board the trips of the route at each route stop.
 * @param alightingAllowed whether passengers can alight from the trips of the route at each route stop.
 */
record RouteTraversal(int[] stopTimes, Route[] routes, int[] firstRouteStops, int[] routeStops,
                      boolean[] boardingAllowed, boolean[] alightingAllowed) {

    /**
     * Gets the number of stops of a route.
     */
    int numberOfStops(int routeIdx) {
        return firstRouteStops[routeIdx + 1] - firstRouteStops[routeIdx];
    }
}
