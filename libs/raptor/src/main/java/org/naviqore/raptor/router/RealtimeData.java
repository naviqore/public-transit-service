package org.naviqore.raptor.router;

import lombok.Getter;
import org.naviqore.utils.cache.EvictionCache;

/**
 * The data a realtime layer routes with (see {@link RealtimeLayer}): the stops, routes and trip transfers of the router
 * with the realtime routes, numbered and ordered among them as a router built with the realtime trips would, and stop
 * times of their own on the days the layer changes.
 */
@Getter
final class RealtimeData implements RaptorData {

    private final RaptorRouter router;
    private final Lookup lookup;
    private final StopContext stopContext;
    private final RouteTraversal routeTraversal;
    private final TripTransfers tripTransfers;
    private final StopTimeProvider stopTimeProvider;

    RealtimeData(RaptorRouter router, Lookup lookup, StopContext stopContext, RouteTraversal routeTraversal,
                 TripTransfers tripTransfers, RealtimeRoutes realtimeRoutes, int stopTimeCacheSize,
                 EvictionCache.Strategy stopTimeCacheStrategy) {
        this.router = router;
        this.lookup = lookup;
        this.stopContext = stopContext;
        this.routeTraversal = routeTraversal;
        this.tripTransfers = tripTransfers;
        this.stopTimeProvider = new StopTimeProvider(this, router.getStopTimeProvider(), realtimeRoutes,
                stopTimeCacheSize, stopTimeCacheStrategy);
    }
}
