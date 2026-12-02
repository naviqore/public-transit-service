package org.naviqore.raptor.router;

import org.junit.jupiter.api.Test;
import org.naviqore.raptor.*;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Over a time window, the isolines from several source stops reach every stop that the isolines from one of them reach:
 * a journey starts at a source stop or after a walk from one, and each start has a window of its own, in which its
 * first trip leaves (routing backward: its last trip arrives). An earlier start at a stop hides neither a later one
 * there nor an arrival on a trip, which may board a trip after the window of the start.
 */
class RaptorRouterIsolineRangeStartsTest {

    private static final OffsetDateTime START_OF_DAY = RaptorRouterTestBuilder.DEFAULT_REFERENCE_DATE.atStartOfDay(
            RaptorRouterTestBuilder.DEFAULT_ZONE_ID).toOffsetDateTime();

    private static OffsetDateTime at(int hour, int minute) {
        return START_OF_DAY.plusHours(hour).plusMinutes(minute);
    }

    private static RaptorRouterBuilder builder(String... stops) {
        RaptorRouterBuilder builder = RaptorRouter.builder(RaptorConfig.defaults());
        for (String stop : stops) {
            builder.addStop(stop);
        }
        return builder;
    }

    private static void addTrip(RaptorRouterBuilder builder, String routeId, String from, int departure, String to,
                                int arrival) {
        builder.addRoute(routeId, RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of(from, to));
        builder.addTrip(routeId + "-0", routeId);
        builder.addStopTime(routeId, routeId + "-0", 0, from, departure * 60, departure * 60);
        builder.addStopTime(routeId, routeId + "-0", 1, to, arrival * 60, arrival * 60);
    }

    private static void assertLeg(Leg leg, Leg.Type type, String from, OffsetDateTime departure, String to,
                                  OffsetDateTime arrival) {
        assertEquals(type, leg.getType());
        assertEquals(from, leg.getFromStopId());
        assertEquals(departure, leg.getDepartureTime());
        assertEquals(to, leg.getToStopId());
        assertEquals(arrival, leg.getArrivalTime());
    }

    @Test
    void aStopWalkedToFromTwoSourceStops_isBoardedInTheWindowOfEither() {
        // X is two minutes' walk from A and five from B, and a trip leaves X at 08:08: over five minutes from 08:00,
        // the walk from B catches it leaving at 08:03, the walk from A, which reaches X earlier, only after the window
        RaptorRouterBuilder builder = builder("A", "B", "X", "T");
        builder.addTransfer("A", "X", 120);
        builder.addTransfer("B", "X", 300);
        addTrip(builder, "R", "X", 8 * 60 + 8, "T", 8 * 60 + 20);
        RaptorAlgorithm raptor = builder.build();
        Duration window = Duration.ofMinutes(5);

        assertNull(raptor.isolineRangeQuery(Map.of("A", at(8, 0)), TimeType.DEPARTURE, window, QueryConfig.defaults())
                .get("T"));
        for (Map<String, OffsetDateTime> sources : List.of(Map.of("B", at(8, 0)),
                Map.of("A", at(8, 0), "B", at(8, 0)))) {
            Connection toT = raptor.isolineRangeQuery(sources, TimeType.DEPARTURE, window, QueryConfig.defaults())
                    .get("T");

            assertNotNull(toT);
            assertEquals(2, toT.getLegs().size());
            assertLeg(toT.getLegs().get(0), Leg.Type.WALK_TRANSFER, "B", at(8, 3), "X", at(8, 8));
            assertLeg(toT.getLegs().get(1), Leg.Type.ROUTE, "X", at(8, 8), "T", at(8, 20));
        }
    }

    @Test
    void aStopWalkedFromToTwoSourceStops_isAlightedAtInTheWindowOfEither_routingBackward() {
        // the mirror: a trip reaches X at 07:52, two minutes' walk from A and five from B; over the five minutes up to
        // 08:00, the walk to B arrives in the window, at 07:57, the walk to A before it
        RaptorRouterBuilder builder = builder("A", "B", "X", "T");
        builder.addTransfer("X", "A", 120);
        builder.addTransfer("X", "B", 300);
        addTrip(builder, "R", "T", 7 * 60 + 40, "X", 7 * 60 + 52);
        RaptorAlgorithm raptor = builder.build();
        Duration window = Duration.ofMinutes(5);

        for (Map<String, OffsetDateTime> sources : List.of(Map.of("B", at(8, 0)),
                Map.of("A", at(8, 0), "B", at(8, 0)))) {
            Connection fromT = raptor.isolineRangeQuery(sources, TimeType.ARRIVAL, window, QueryConfig.defaults())
                    .get("T");

            assertNotNull(fromT);
            assertEquals(2, fromT.getLegs().size());
            assertLeg(fromT.getLegs().get(0), Leg.Type.ROUTE, "T", at(7, 40), "X", at(7, 52));
            assertLeg(fromT.getLegs().get(1), Leg.Type.WALK_TRANSFER, "X", at(7, 52), "B", at(7, 57));
        }
    }

    @Test
    void aSourceStopWhoseWindowReachesTheNextDay_isScannedOnThatDay_besideAnEarlierSourceStop() {
        // a router that scans the day of a query only: B starts at 23:58, and its trip leaves at 00:01 of the next day,
        // in the five minutes after; A starts at 23:30, and its five minutes end on the day
        RaptorRouterBuilder builder = RaptorRouter.builder(RaptorConfig.builder().daysToScan(1).build());
        for (String stop : List.of("A", "B", "T", "Y")) {
            builder.addStop(stop);
        }
        addTrip(builder, "R", "B", 1, "T", 10);
        addTrip(builder, "Q", "A", 23 * 60 + 40, "Y", 23 * 60 + 50);
        RaptorAlgorithm raptor = builder.build();
        Duration window = Duration.ofMinutes(5);

        for (Map<String, OffsetDateTime> sources : List.of(Map.of("B", at(23, 58)),
                Map.of("A", at(23, 30), "B", at(23, 58)))) {
            Connection toT = raptor.isolineRangeQuery(sources, TimeType.DEPARTURE, window, QueryConfig.defaults())
                    .get("T");
            assertNotNull(toT);
            assertEquals(at(24, 10), toT.getArrivalTime());

            List<Connection> connections = raptor.connectionRangeQuery(sources, Map.of("T", 0), TimeType.DEPARTURE,
                    window, QueryConfig.defaults());
            assertEquals(1, connections.size());
            assertEquals(at(24, 1), connections.getFirst().getDepartureTime());
        }
    }

    @Test
    void aSourceStopReachedOnATrip_isChangedAtAfterItsWindow() {
        // a bus leaves B at 08:08 and reaches A at 08:10, where a train leaves at 08:20: over ten minutes from 08:01
        // at A and 08:04 at B, the train leaves after the window of A, but the bus from B changes to it
        RaptorRouterBuilder builder = builder("A", "B", "Z");
        addTrip(builder, "BUS", "B", 8 * 60 + 8, "A", 8 * 60 + 10);
        addTrip(builder, "TRAIN", "A", 8 * 60 + 20, "Z", 8 * 60 + 50);
        RaptorAlgorithm raptor = builder.build();
        Duration window = Duration.ofMinutes(10);

        assertNull(raptor.isolineRangeQuery(Map.of("A", at(8, 1)), TimeType.DEPARTURE, window, QueryConfig.defaults())
                .get("Z"));
        for (Map<String, OffsetDateTime> sources : List.of(Map.of("B", at(8, 4)),
                Map.of("A", at(8, 1), "B", at(8, 4)))) {
            Connection toZ = raptor.isolineRangeQuery(sources, TimeType.DEPARTURE, window, QueryConfig.defaults())
                    .get("Z");

            assertNotNull(toZ);
            assertEquals(2, toZ.getLegs().size());
            assertLeg(toZ.getLegs().get(0), Leg.Type.ROUTE, "B", at(8, 8), "A", at(8, 10));
            assertLeg(toZ.getLegs().get(1), Leg.Type.ROUTE, "A", at(8, 20), "Z", at(8, 50));
        }
    }

    @Test
    void aSourceStopLeftOnATrip_isChangedAtBeforeItsWindow_routingBackward() {
        // the mirror: a train reaches A at 07:50, where a bus leaves at 07:52 and reaches B at 07:58; over the ten
        // minutes up to 08:09 at A and 08:06 at B, the train arrives before the window of A, but changes to the bus
        RaptorRouterBuilder builder = builder("A", "B", "Z");
        addTrip(builder, "TRAIN", "Z", 7 * 60 + 40, "A", 7 * 60 + 50);
        addTrip(builder, "BUS", "A", 7 * 60 + 52, "B", 7 * 60 + 58);
        RaptorAlgorithm raptor = builder.build();
        Duration window = Duration.ofMinutes(10);

        for (Map<String, OffsetDateTime> sources : List.of(Map.of("B", at(8, 6)),
                Map.of("A", at(8, 9), "B", at(8, 6)))) {
            Connection fromZ = raptor.isolineRangeQuery(sources, TimeType.ARRIVAL, window, QueryConfig.defaults())
                    .get("Z");

            assertNotNull(fromZ);
            assertEquals(2, fromZ.getLegs().size());
            assertLeg(fromZ.getLegs().get(0), Leg.Type.ROUTE, "Z", at(7, 40), "A", at(7, 50));
            assertLeg(fromZ.getLegs().get(1), Leg.Type.ROUTE, "A", at(7, 52), "B", at(7, 58));
        }
    }

    @Test
    void aStopWalkedToFromASourceStop_isChangedAtAfterItsWindow() {
        // X is a minute's walk from A; a bus leaves A at 08:05 and reaches X at 08:07, where a train leaves at 08:30:
        // over ten minutes from 08:00, the walk to X is too early for the train, but the bus changes to it
        RaptorRouterBuilder builder = builder("A", "X", "Z");
        builder.addTransfer("A", "X", 60);
        addTrip(builder, "BUS", "A", 8 * 60 + 5, "X", 8 * 60 + 7);
        addTrip(builder, "TRAIN", "X", 8 * 60 + 30, "Z", 9 * 60);
        RaptorAlgorithm raptor = builder.build();

        Connection toZ = raptor.isolineRangeQuery(Map.of("A", at(8, 0)), TimeType.DEPARTURE, Duration.ofMinutes(10),
                QueryConfig.defaults()).get("Z");

        assertNotNull(toZ);
        assertEquals(2, toZ.getLegs().size());
        assertLeg(toZ.getLegs().get(0), Leg.Type.ROUTE, "A", at(8, 5), "X", at(8, 7));
        assertLeg(toZ.getLegs().get(1), Leg.Type.ROUTE, "X", at(8, 30), "Z", at(9, 0));
    }

    @Test
    void aLaterTripALaterStartIsInTimeFor_isRiddenBesideTheEarlierOne() {
        // X is a minute's walk from A and eight from B; R runs X - P at 08:10 and 08:18 and S runs P - Z at 08:26. P
        // refuses transfers, except from the R of 08:18 to S. Over five minutes from 08:00 at A and B and from 08:16
        // at X, the walk from B is in time for the R of 08:10, but only X's own start for the R of 08:18, which
        // alone leads to Z
        RaptorRouterBuilder builder = builder("A", "B", "X", "P", "Z");
        builder.addTransfer("A", "X", 60);
        builder.addTransfer("B", "X", 480);
        builder.addRoute("R", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("X", "P"));
        for (int[] trip : new int[][]{{0, 8 * 60 + 10}, {1, 8 * 60 + 18}}) {
            builder.addTrip("R-" + trip[0], "R");
            builder.addStopTime("R", "R-" + trip[0], 0, "X", trip[1] * 60, trip[1] * 60);
            builder.addStopTime("R", "R-" + trip[0], 1, "P", (trip[1] + 5) * 60, (trip[1] + 5) * 60);
        }
        addTrip(builder, "S", "P", 8 * 60 + 26, "Z", 8 * 60 + 30);
        builder.refuseTransfers("P", "P");
        builder.addTripTransfer(
                new TripTransfer("P", null, "R-1", "P", null, "S-0", TripTransfer.Type.MINIMUM_TIME, 0));
        RaptorAlgorithm raptor = builder.build();

        for (Map<String, OffsetDateTime> sources : List.of(Map.of("X", at(8, 16)),
                Map.of("A", at(8, 0), "X", at(8, 16)), Map.of("A", at(8, 0), "B", at(8, 0), "X", at(8, 16)))) {
            Connection toZ = raptor.isolineRangeQuery(sources, TimeType.DEPARTURE, Duration.ofMinutes(5),
                    QueryConfig.defaults()).get("Z");

            assertNotNull(toZ);
            assertEquals(2, toZ.getLegs().size());
            assertLeg(toZ.getLegs().get(0), Leg.Type.ROUTE, "X", at(8, 18), "P", at(8, 23));
            assertLeg(toZ.getLegs().get(1), Leg.Type.ROUTE, "P", at(8, 26), "Z", at(8, 30));
        }
    }
}
