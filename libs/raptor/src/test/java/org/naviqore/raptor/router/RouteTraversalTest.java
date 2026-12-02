package org.naviqore.raptor.router;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The route traversal holds the route stops of the routes one route after the other, which a scan reads stop by stop.
 * <p>
 * Route R1 runs from A by B to C and only picks up passengers at B; route R2 runs from C to A.
 */
class RouteTraversalTest {

    private final RaptorRouter router = build();
    private final RouteTraversal routeTraversal = router.getRouteTraversal();

    private static RaptorRouter build() {
        RaptorRouterBuilder builder = RaptorRouter.builder(RaptorConfig.defaults());
        List.of("A", "B", "C").forEach(builder::addStop);
        builder.addRoute("R1", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("A", "B", "C"));
        builder.addTrip("R1-1", "R1");
        builder.addStopTime("R1", "R1-1", 0, "A", 8 * 3600, 8 * 3600);
        builder.addStopTime("R1", "R1-1", 1, "B", 9 * 3600, 9 * 3600, true, false);
        builder.addStopTime("R1", "R1-1", 2, "C", 10 * 3600, 10 * 3600);
        builder.addRoute("R2", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("C", "A"));
        builder.addTrip("R2-1", "R2");
        builder.addStopTime("R2", "R2-1", 0, "C", 11 * 3600, 11 * 3600);
        builder.addStopTime("R2", "R2-1", 1, "A", 12 * 3600, 12 * 3600);
        return builder.build();
    }

    @Test
    void routeStops_areTheStopsOfEachRouteInItsOrder() {
        assertEquals(List.of("A", "B", "C"), stops("R1"));
        assertEquals(List.of("C", "A"), stops("R2"));
    }

    @Test
    void numberOfStops_isThatOfEachRoute() {
        assertEquals(3, routeTraversal.numberOfStops(route("R1")));
        assertEquals(2, routeTraversal.numberOfStops(route("R2")));
        assertEquals(5, routeTraversal.routeStops().length);
    }

    @Test
    void boardingAndAlighting_areThoseOfEachRouteStop() {
        int from = routeTraversal.firstRouteStops()[route("R1")];
        assertArrayEquals(new boolean[]{true, true, true},
                Arrays.copyOfRange(routeTraversal.boardingAllowed(), from, from + 3));
        assertArrayEquals(new boolean[]{true, false, true},
                Arrays.copyOfRange(routeTraversal.alightingAllowed(), from, from + 3));
    }

    /**
     * The ids of the stops that the route traversal holds for a route, in its order.
     */
    private List<String> stops(String routeId) {
        int[] firstRouteStops = routeTraversal.firstRouteStops();
        int routeIdx = route(routeId);
        List<String> stopIds = new ArrayList<>();
        for (int i = firstRouteStops[routeIdx]; i < firstRouteStops[routeIdx + 1]; i++) {
            stopIds.add(router.getStopContext().stops()[routeTraversal.routeStops()[i]].id());
        }
        return stopIds;
    }

    private int route(String routeId) {
        return Objects.requireNonNull(router.getLookup().routes().get(routeId))[0];
    }
}
