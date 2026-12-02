package org.naviqore.raptor.router;

import org.junit.jupiter.api.Test;
import org.naviqore.raptor.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A stop is reached on a trip, on foot or at the start of the query, and the router keeps these arrivals apart: a trip
 * can be boarded after any of them, after an arrival on a trip once the transfer at the stop has passed, a walk may
 * only continue an arrival on a trip, and a stop is reached at its earliest arrival of all.
 */
class RaptorRouterTripAndWalkArrivalsTest {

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

    /**
     * Adds a route with one trip from its first to its last stop, at the given minutes after the start of the day.
     */
    private static void addTrip(RaptorRouterBuilder builder, String routeId, List<String> stops, int... minutes) {
        builder.addRoute(routeId, RaptorRouterTestBuilder.DEFAULT_ZONE_ID, stops);
        String tripId = routeId + "-0";
        builder.addTrip(tripId, routeId);
        for (int i = 0; i < stops.size(); i++) {
            builder.addStopTime(routeId, tripId, i, stops.get(i), minutes[i] * 60, minutes[i] * 60);
        }
    }

    private static void assertArrival(Connection connection, OffsetDateTime arrival, int routeLegs, int walks) {
        assertEquals(arrival, connection.getArrivalTime());
        assertEquals(routeLegs, connection.getRouteLegs().size());
        assertEquals(walks, connection.getWalkTransfers().size());
    }

    @Test
    void walkOnFromALaterTripArrival_atAStopReachedOnFootBefore() {
        // S is reached on foot from A at 08:05; the trips A - X - S reach it again at 08:30, which is the arrival to
        // walk on from to T, since a walk may not continue the walk to S
        RaptorRouterBuilder builder = builder("A", "X", "S", "T");
        addTrip(builder, "R1", List.of("A", "X"), 8 * 60, 8 * 60 + 10);
        addTrip(builder, "R2", List.of("X", "S"), 8 * 60 + 20, 8 * 60 + 30);
        builder.addTransfer("A", "S", 300);
        builder.addTransfer("S", "T", 300);
        RaptorAlgorithm raptor = builder.build();

        Map<String, Connection> isolines = raptor.isolineQuery(Map.of("A", at(8, 0)), TimeType.DEPARTURE,
                QueryConfig.defaults());
        assertArrival(isolines.get("S"), at(8, 5), 0, 1);
        assertArrival(isolines.get("T"), at(8, 35), 2, 1);

        List<Connection> connections = raptor.connectionQuery(Map.of("A", at(8, 0)), Map.of("T", 0), TimeType.DEPARTURE,
                QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertArrival(connections.getFirst(), at(8, 35), 2, 1);
    }

    @Test
    void walkOnFromALaterTripArrival_routingBackward() {
        // the mirror image: S reaches A on foot by 08:55, and the trips S - X - A, leaving S at 08:30, are the arrival
        // on a trip to walk on from to T, routing backward: the walks to A and to S
        RaptorRouterBuilder builder = builder("T", "S", "X", "A");
        addTrip(builder, "R2", List.of("S", "X"), 8 * 60 + 30, 8 * 60 + 40);
        addTrip(builder, "R1", List.of("X", "A"), 8 * 60 + 50, 9 * 60);
        builder.addTransfer("S", "A", 300);
        builder.addTransfer("T", "S", 300);
        RaptorAlgorithm raptor = builder.build();

        List<Connection> connections = raptor.connectionQuery(Map.of("A", at(9, 0)), Map.of("T", 0), TimeType.ARRIVAL,
                QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(at(8, 25), connections.getFirst().getDepartureTime());
        assertArrival(connections.getFirst(), at(9, 0), 2, 1);
    }

    @Test
    void walksOfARoundDoNotDependOnTheOrderOfTheStops() {
        // in the same round S2 is reached on a trip at 08:12 and, earlier for boarding, on foot from S1 at 08:11: the
        // walk to Q still starts at the arrival on a trip, whichever of S1 and S2 the round walks from first
        RaptorRouterBuilder builder = builder("A", "S1", "S2", "Q");
        addTrip(builder, "R1", List.of("A", "S1"), 8 * 60, 8 * 60 + 10);
        addTrip(builder, "R2", List.of("A", "S2"), 8 * 60, 8 * 60 + 12);
        builder.addTransfer("S1", "S2", 60);
        builder.addTransfer("S2", "Q", 180);
        RaptorAlgorithm raptor = builder.build();

        Map<String, Connection> isolines = raptor.isolineQuery(Map.of("A", at(8, 0)), TimeType.DEPARTURE,
                QueryConfig.defaults());
        assertArrival(isolines.get("Q"), at(8, 15), 1, 1);
    }

    @Test
    void aSourceStopKeepsItsOwnTimeAgainstALaterWalk() {
        // the walk from A reaches B at 08:06, within the same stop transfer time after B's own time of 08:05: B still
        // boards the trip leaving at 08:05
        RaptorRouterBuilder builder = builder("A", "B", "C");
        builder.addRoute("R", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("B", "C"));
        builder.addTrip("R-0", "R").addTrip("R-1", "R");
        builder.addStopTime("R", "R-0", 0, "B", (8 * 60 + 5) * 60, (8 * 60 + 5) * 60);
        builder.addStopTime("R", "R-0", 1, "C", (8 * 60 + 15) * 60, (8 * 60 + 15) * 60);
        builder.addStopTime("R", "R-1", 0, "B", (8 * 60 + 35) * 60, (8 * 60 + 35) * 60);
        builder.addStopTime("R", "R-1", 1, "C", (8 * 60 + 45) * 60, (8 * 60 + 45) * 60);
        builder.addTransfer("A", "B", 360);
        RaptorAlgorithm raptor = builder.build();

        List<Connection> connections = raptor.connectionQuery(Map.of("A", at(8, 0), "B", at(8, 5)), Map.of("C", 0),
                TimeType.DEPARTURE, QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(at(8, 5), connections.getFirst().getDepartureTime());
        assertArrival(connections.getFirst(), at(8, 15), 1, 0);
    }

    @Test
    void aStopIsReachedAtItsEarliestArrival_onATripRatherThanByALaterWalk() {
        // P is reached on a trip at 08:12, and on foot from P2 at 08:13, which is earlier for boarding a trip at P, but
        // later to end at P
        RaptorRouterBuilder builder = builder("A", "P", "P2");
        addTrip(builder, "R1", List.of("A", "P"), 8 * 60, 8 * 60 + 12);
        addTrip(builder, "R2", List.of("A", "P2"), 8 * 60, 8 * 60 + 10);
        builder.addTransfer("P2", "P", 180);
        RaptorAlgorithm raptor = builder.build();

        Map<String, Connection> isolines = raptor.isolineQuery(Map.of("A", at(8, 0)), TimeType.DEPARTURE,
                QueryConfig.defaults());
        assertArrival(isolines.get("P"), at(8, 12), 1, 0);

        List<Connection> connections = raptor.connectionQuery(Map.of("A", at(8, 0)), Map.of("P", 0), TimeType.DEPARTURE,
                QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertArrival(connections.getFirst(), at(8, 12), 1, 0);
        assertTrue(connections.getFirst().getLegs().stream().noneMatch(leg -> leg.getType() == Leg.Type.WALK_TRANSFER));
    }

    @Test
    void aLaterWalkBoardsBeforeATripArrival_underALongerMinimumTransferDuration() {
        // X is reached on a trip at 08:00 and on foot from W at 08:05, after a walk of five minutes and the ten minutes
        // the query asks for a transfer, which is longer than the two minutes of X. A trip is boarded right after the
        // walk, but only at 08:10 after the trip: the walk alone is in time for the trip leaving X at 08:07
        RaptorRouterBuilder builder = builder("A", "W", "X", "Z");
        addTrip(builder, "R", List.of("A", "X"), 7 * 60 + 40, 8 * 60);
        addTrip(builder, "Q", List.of("A", "W"), 7 * 60 + 35, 7 * 60 + 50);
        addTrip(builder, "T1", List.of("X", "Z"), 8 * 60 + 7, 8 * 60 + 20);
        addTrip(builder, "T2", List.of("X", "Z"), 8 * 60 + 30, 8 * 60 + 43);
        builder.addTransfer("W", "X", 300);
        builder.addTransfer("X", "X", 120);
        RaptorAlgorithm raptor = builder.build();
        QueryConfig config = QueryConfig.builder().minimumTransferDuration(600).build();

        List<Connection> connections = raptor.connectionQuery(Map.of("A", at(7, 30)), Map.of("Z", 0),
                TimeType.DEPARTURE, config);
        assertEquals(1, connections.size());
        assertEquals(at(7, 35), connections.getFirst().getDepartureTime());
        assertArrival(connections.getFirst(), at(8, 20), 2, 1);
    }

    @Test
    void aLaterWalkBoardsBeforeATripArrival_routingBackward() {
        // the mirror image: X is left on a trip at 08:00 and on foot by 07:55, the ten minutes and a walk of five
        // before the trip leaving W at 08:10. The trip from X is reached by 07:50 only, the walk by 07:55: the trip
        // reaching X at 07:53 is in time for the walk alone
        RaptorRouterBuilder builder = builder("Z", "X", "W", "A");
        addTrip(builder, "R", List.of("X", "A"), 8 * 60, 8 * 60 + 20);
        addTrip(builder, "Q", List.of("W", "A"), 8 * 60 + 10, 8 * 60 + 25);
        addTrip(builder, "T1", List.of("Z", "X"), 7 * 60 + 40, 7 * 60 + 53);
        addTrip(builder, "T2", List.of("Z", "X"), 7 * 60 + 17, 7 * 60 + 30);
        builder.addTransfer("X", "W", 300);
        builder.addTransfer("X", "X", 120);
        RaptorAlgorithm raptor = builder.build();
        QueryConfig config = QueryConfig.builder().minimumTransferDuration(600).build();

        List<Connection> connections = raptor.connectionQuery(Map.of("A", at(8, 30)), Map.of("Z", 0), TimeType.ARRIVAL,
                config);
        assertEquals(1, connections.size());
        assertEquals(at(7, 40), connections.getFirst().getDepartureTime());
        assertArrival(connections.getFirst(), at(8, 25), 2, 1);
    }

}
