package org.naviqore.raptor.router;

import org.junit.jupiter.api.Test;
import org.naviqore.raptor.QueryConfig;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The stop times of a day hold, for each stop, the routes at it that run on the day, which a round scans.
 * <p>
 * Route R1 runs from A to B, route R2 from A to C and route R3 from B to C: R1 and R3 on the first day, R2 on the
 * second, and none on the third.
 */
class StopTimeProviderTest {

    private static final LocalDate FIRST_DAY = RaptorRouterTestBuilder.DEFAULT_REFERENCE_DATE;
    private static final LocalDate SECOND_DAY = FIRST_DAY.plusDays(1);
    private static final LocalDate THIRD_DAY = FIRST_DAY.plusDays(2);
    private static final Map<LocalDate, Set<String>> RUNNING_ROUTES = Map.of(FIRST_DAY, Set.of("R1", "R3"), SECOND_DAY,
            Set.of("R2"));

    private final RaptorRouter router = build();

    private static RaptorRouter build() {
        RaptorConfig config = RaptorConfig.builder().maskProvider(new RunningRoutesMasker()).build();
        RaptorRouterBuilder builder = RaptorRouter.builder(config);
        List.of("A", "B", "C").forEach(builder::addStop);
        addRoute(builder, "R1", "A", "B");
        addRoute(builder, "R2", "A", "C");
        addRoute(builder, "R3", "B", "C");
        return builder.build();
    }

    private static void addRoute(RaptorRouterBuilder builder, String routeId, String from, String to) {
        String tripId = routeId + "-1";
        builder.addRoute(routeId, RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of(from, to));
        builder.addTrip(tripId, routeId);
        builder.addStopTime(routeId, tripId, 0, from, 8 * 3600, 8 * 3600);
        builder.addStopTime(routeId, tripId, 1, to, 9 * 3600, 9 * 3600);
    }

    @Test
    void stopRoutes_areTheRoutesAtAStopRunningOnTheDay() {
        assertEquals(routes("R1"), stopRoutes("A", FIRST_DAY));
        assertEquals(routes("R1", "R3"), stopRoutes("B", FIRST_DAY));
        assertEquals(routes("R3"), stopRoutes("C", FIRST_DAY));

        assertEquals(routes("R2"), stopRoutes("A", SECOND_DAY));
        assertEquals(routes(), stopRoutes("B", SECOND_DAY));
        assertEquals(routes("R2"), stopRoutes("C", SECOND_DAY));
    }

    @Test
    void stopRoutes_areNoneOnADayWithoutTrips() {
        for (String stopId : List.of("A", "B", "C")) {
            assertEquals(routes(), stopRoutes(stopId, THIRD_DAY), "at " + stopId);
        }
    }

    /**
     * The indices of the routes at a stop that the stop times of a date hold.
     */
    private Set<Integer> stopRoutes(String stopId, LocalDate date) {
        DayStopTimes day = router.getStopTimeProvider().getStopTimesForDate(date, QueryConfig.defaults());
        int stopIdx = Objects.requireNonNull(router.getLookup().stops().get(stopId));
        return Arrays.stream(day.stopRoutes(), day.stopRouteIdx()[stopIdx], day.stopRouteIdx()[stopIdx + 1])
                .boxed()
                .collect(Collectors.toSet());
    }

    private Set<Integer> routes(String... routeIds) {
        return Arrays.stream(routeIds)
                .flatMapToInt(routeId -> Arrays.stream(Objects.requireNonNull(router.getLookup().routes().get(routeId))))
                .boxed()
                .collect(Collectors.toSet());
    }

    /**
     * Runs the trips of the routes that {@link #RUNNING_ROUTES} names for a date.
     */
    private static final class RunningRoutesMasker implements RaptorTripMaskProvider {

        private Map<String, String[]> tripIds = Map.of();

        @Override
        public void setTripIds(Map<String, String[]> routeTripIds) {
            this.tripIds = routeTripIds;
        }

        @Override
        public String getServiceIdForDate(LocalDate date) {
            return date.toString();
        }

        @Override
        public DayTripMask getDayTripMask(LocalDate date, QueryConfig queryConfig) {
            Map<String, RouteTripMask> tripMasks = new HashMap<>();
            tripIds.forEach((routeId, trips) -> {
                boolean[] tripMask = new boolean[trips.length];
                Arrays.fill(tripMask, RUNNING_ROUTES.getOrDefault(date, Set.of()).contains(routeId));
                tripMasks.put(routeId, new RouteTripMask(tripMask));
            });
            return new DayTripMask(getServiceIdForDate(date), date, tripMasks);
        }
    }
}
