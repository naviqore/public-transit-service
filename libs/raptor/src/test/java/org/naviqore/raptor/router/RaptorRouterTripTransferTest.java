package org.naviqore.raptor.router;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.naviqore.raptor.*;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Transfers between particular routes or trips: the most specific one applies to a pair of trips, the stops' walks and
 * same stop transfer times where none does, and a trip transfer that refuses a change or takes longer than the stop
 * never hides another arrival at the stop. A later trip that a trip transfer allows to change is found on another
 * service day too, and a trip boarded along a trip transfer leads to no later trip that transfer refuses. Of two trips
 * of a route that each change to a trip of their own, either is followed, and of trips leaving at the same time, the
 * faster one leads. A vehicle continues from the last call of a trip to the first call of the next, as the trip of its
 * service day, or of the next one if that leaves earlier in the day; a trip of another day is changed to by the next
 * rule, and a vehicle that continues on a later day alone is reached on that day. A route calling twice at a stop is
 * changed to at the call reached in time. A search ends where trip transfers lead in a circle.
 */
class RaptorRouterTripTransferTest {

    private static final OffsetDateTime START_OF_DAY = RaptorRouterTestBuilder.DEFAULT_REFERENCE_DATE.atStartOfDay(
            RaptorRouterTestBuilder.DEFAULT_ZONE_ID).toOffsetDateTime();

    private static OffsetDateTime at(int hour, int minute) {
        return START_OF_DAY.plusHours(hour).plusMinutes(minute);
    }

    /**
     * A router that scans the day of a query only, so that no trip of another day is found where none of the day is.
     */
    private static RaptorRouterBuilder builder(String... stops) {
        return builder(RaptorConfig.builder().daysToScan(1).build(), stops);
    }

    private static RaptorRouterBuilder builder(RaptorConfig config, String... stops) {
        RaptorRouterBuilder builder = RaptorRouter.builder(config);
        for (String stop : stops) {
            builder.addStop(stop);
        }
        return builder;
    }

    /**
     * Adds a route with a trip at each start time, in minutes after the start of the day, each reaching the following
     * stops after the given minutes; trip {@code i} is named route-{@code i}.
     */
    private static void addRoute(RaptorRouterBuilder builder, String routeId, List<String> stops, int[] travel,
                                 int... starts) {
        builder.addRoute(routeId, RaptorRouterTestBuilder.DEFAULT_ZONE_ID, stops);
        for (int i = 0; i < starts.length; i++) {
            String tripId = routeId + "-" + i;
            builder.addTrip(tripId, routeId);
            for (int s = 0; s < stops.size(); s++) {
                int time = (starts[i] + travel[s]) * 60;
                builder.addStopTime(routeId, tripId, s, stops.get(s), time, time);
            }
        }
    }

    private static TripTransfer trips(String fromStop, String fromTrip, String toStop, String toTrip,
                                      TripTransfer.Type type, int duration) {
        return new TripTransfer(fromStop, null, fromTrip, toStop, null, toTrip, type, duration);
    }

    private static List<Connection> route(RaptorAlgorithm raptor, Map<String, OffsetDateTime> sources, String target,
                                          QueryConfig config) {
        return raptor.connectionQuery(sources, Map.of(target, 0), TimeType.DEPARTURE, config);
    }

    private static List<String> tripsOf(Connection connection) {
        return connection.getRouteLegs().stream().map(Leg::getTripId).toList();
    }

    /**
     * X runs A - C every 30 minutes from 08:00, reaching C after 10; Y runs C - D every hour from 08:40, reaching D
     * after 10. C refuses transfers, except from the X of 08:30 to the Y of 08:40 and from the X of 09:30 to the Y of
     * 09:40, in no time: every other X changes to Y, and the first X that runs is not one of them.
     */
    private static RaptorAlgorithm everyOtherTripChanges() {
        RaptorRouterBuilder builder = builder("A", "C", "D");
        addRoute(builder, "X", List.of("A", "C"), new int[]{0, 10}, 8 * 60, 8 * 60 + 30, 9 * 60, 9 * 60 + 30);
        addRoute(builder, "Y", List.of("C", "D"), new int[]{0, 10}, 8 * 60 + 40, 9 * 60 + 40);
        builder.refuseTransfers("C", "C");
        builder.addTripTransfer(trips("C", "X-1", "C", "Y-0", TripTransfer.Type.MINIMUM_TIME, 0));
        builder.addTripTransfer(trips("C", "X-3", "C", "Y-1", TripTransfer.Type.MINIMUM_TIME, 0));
        return builder.build();
    }

    /**
     * P runs A - C, reaching C at 08:00; X runs C - D at 08:05 and 08:10, Y runs D - E at 08:25. C and D refuse
     * transfers, except from P to the X of 08:05 and from the X of 08:10 to Y, and from P to the X of 08:10 if it may.
     */
    private static RaptorAlgorithm changesAlongTwoTripTransfers(boolean toLaterTrip) {
        RaptorRouterBuilder builder = builder("A", "C", "D", "E");
        addRoute(builder, "P", List.of("A", "C"), new int[]{0, 10}, 7 * 60 + 50);
        addRoute(builder, "X", List.of("C", "D"), new int[]{0, 10}, 8 * 60 + 5, 8 * 60 + 10);
        addRoute(builder, "Y", List.of("D", "E"), new int[]{0, 10}, 8 * 60 + 25);
        builder.refuseTransfers("C", "C");
        builder.refuseTransfers("D", "D");
        builder.addTripTransfer(trips("C", "P-0", "C", "X-0", TripTransfer.Type.MINIMUM_TIME, 0));
        if (toLaterTrip) {
            builder.addTripTransfer(trips("C", "P-0", "C", "X-1", TripTransfer.Type.MINIMUM_TIME, 0));
        }
        builder.addTripTransfer(trips("D", "X-1", "D", "Y-0", TripTransfer.Type.MINIMUM_TIME, 0));
        return builder.build();
    }

    /**
     * F runs S - A at 07:40 and 07:45, reaching A after 10; L runs A - C - B - C - D at 08:00, calling at C at 08:10
     * and again at 08:30; Y runs C - E at 08:15 and 08:35, reaching E after 10. C refuses transfers, except from L to
     * the trips of Y the trip transfers name.
     */
    private static RaptorAlgorithm routeCallingTwiceWhereItChanges(String... tripsOfY) {
        RaptorRouterBuilder builder = builder("S", "A", "B", "C", "D", "E");
        addRoute(builder, "F", List.of("S", "A"), new int[]{0, 10}, 7 * 60 + 40, 7 * 60 + 45);
        addRoute(builder, "L", List.of("A", "C", "B", "C", "D"), new int[]{0, 10, 20, 30, 40}, 8 * 60);
        addRoute(builder, "Y", List.of("C", "E"), new int[]{0, 10}, 8 * 60 + 15, 8 * 60 + 35);
        builder.refuseTransfers("C", "C");
        for (String trip : tripsOfY) {
            builder.addTripTransfer(trips("C", "L-0", "C", trip, TripTransfer.Type.MINIMUM_TIME, 0));
        }
        return builder.build();
    }

    /**
     * P and Q run S - C, reaching C at 08:00; X runs C - D at 08:05 and 08:10, reaching D after 10, and Y runs D - E at
     * 08:30. P may change to the X of 08:05 only, Q to the X of 08:10 only, and only the X of 08:10 may change to Y.
     *
     * @param refusals whether trip transfers refuse the other changes, or take too long for them.
     */
    private static RaptorAlgorithm feedersOfDifferentTrips(boolean refusals) {
        RaptorRouterBuilder builder = builder("S", "C", "D", "E");
        addRoute(builder, "P", List.of("S", "C"), new int[]{0, 10}, 7 * 60 + 50);
        addRoute(builder, "Q", List.of("S", "C"), new int[]{0, 10}, 7 * 60 + 50);
        addRoute(builder, "X", List.of("C", "D"), new int[]{0, 10}, 8 * 60 + 5, 8 * 60 + 10);
        addRoute(builder, "Y", List.of("D", "E"), new int[]{0, 10}, 8 * 60 + 30);
        builder.addTripTransfer(trips("C", "P-0", "C", "X-0", TripTransfer.Type.MINIMUM_TIME, 0));
        builder.addTripTransfer(trips("C", "Q-0", "C", "X-1", TripTransfer.Type.MINIMUM_TIME, 0));
        builder.addTripTransfer(trips("D", "X-1", "D", "Y-0", TripTransfer.Type.MINIMUM_TIME, 0));
        if (refusals) {
            builder.addTripTransfer(trips("C", "P-0", "C", "X-1", TripTransfer.Type.NOT_POSSIBLE, 0));
            builder.addTripTransfer(trips("C", "Q-0", "C", "X-0", TripTransfer.Type.NOT_POSSIBLE, 0));
            builder.addTripTransfer(trips("D", "X-0", "D", "Y-0", TripTransfer.Type.NOT_POSSIBLE, 0));
        } else {
            // P misses the X of 08:10 by 5 minutes, Q the X of 08:05 by 5, and the X of 08:05 misses Y by 15
            builder.addTripTransfer(trips("C", "P-0", "C", "X-1", TripTransfer.Type.MINIMUM_TIME, 900));
            builder.addTripTransfer(trips("C", "Q-0", "C", "X-0", TripTransfer.Type.MINIMUM_TIME, 600));
            builder.addTripTransfer(trips("D", "X-0", "D", "Y-0", TripTransfer.Type.MINIMUM_TIME, 1800));
        }
        return builder.build();
    }

    /**
     * X runs A - B and Z runs B - A, both at 08:00 at both stops, and Y runs B - T at 08:30, reaching T after 10. Trip
     * transfers of the type given let X change to Z at B and Z to X at A in no time: the trips board each other.
     */
    private static RaptorAlgorithm changesInACircle(TripTransfer.@Nullable Type type) {
        RaptorRouterBuilder builder = builder("A", "B", "T");
        addRoute(builder, "X", List.of("A", "B"), new int[]{0, 0}, 8 * 60);
        addRoute(builder, "Z", List.of("B", "A"), new int[]{0, 0}, 8 * 60);
        addRoute(builder, "Y", List.of("B", "T"), new int[]{0, 10}, 8 * 60 + 30);
        if (type != null) {
            builder.addTripTransfer(trips("B", "X-0", "B", "Z-0", type, 0));
            builder.addTripTransfer(trips("A", "Z-0", "A", "X-0", type, 0));
        }
        return builder.build();
    }

    /**
     * The queries of every kind on {@link #changesInACircle}, each giving when it reaches T (leaves A, routing
     * backward), with no limit to the transfers.
     */
    private static List<Function<RaptorAlgorithm, OffsetDateTime>> queriesInACircle() {
        QueryConfig config = QueryConfig.defaults();
        Duration window = Duration.ofMinutes(10);
        return List.of(raptor -> route(raptor, Map.of("A", at(8, 0)), "T", config).getFirst().getArrivalTime(),
                raptor -> raptor.connectionRangeQuery(Map.of("A", at(8, 0)), Map.of("T", 0), TimeType.DEPARTURE, window,
                        config).getFirst().getArrivalTime(),
                raptor -> raptor.isolineQuery(Map.of("A", at(8, 0)), TimeType.DEPARTURE, config)
                        .get("T")
                        .getArrivalTime(),
                raptor -> raptor.isolineRangeQuery(Map.of("A", at(8, 0)), TimeType.DEPARTURE, window, config)
                        .get("T")
                        .getArrivalTime(),
                raptor -> raptor.connectionQuery(Map.of("T", at(8, 40)), Map.of("A", 0), TimeType.ARRIVAL, config)
                        .getFirst()
                        .getDepartureTime(),
                raptor -> raptor.isolineQuery(Map.of("T", at(8, 40)), TimeType.ARRIVAL, config)
                        .get("A")
                        .getDepartureTime());
    }

    /**
     * P runs S - C at 07:50, reaching C at 08:00; X runs C - B - D at 08:05 and 08:10, reaching B after 3 and D after
     * 10, and Y runs D - E at 08:30. C and D refuse transfers, except from P to the X of 08:05 and from the X of 08:10
     * to Y: the X of 08:05 is ahead at B, but only that of 08:10 changes to Y.
     */
    private static RaptorRouterBuilder laterTripBoardedOnTheRoute(String... stops) {
        RaptorRouterBuilder builder = builder(stops);
        addRoute(builder, "P", List.of("S", "C"), new int[]{0, 10}, 7 * 60 + 50);
        addRoute(builder, "X", List.of("C", "B", "D"), new int[]{0, 3, 10}, 8 * 60 + 5, 8 * 60 + 10);
        addRoute(builder, "Y", List.of("D", "E"), new int[]{0, 10}, 8 * 60 + 30);
        builder.refuseTransfers("C", "C");
        builder.refuseTransfers("D", "D");
        builder.addTripTransfer(trips("C", "P-0", "C", "X-0", TripTransfer.Type.MINIMUM_TIME, 0));
        builder.addTripTransfer(trips("D", "X-1", "D", "Y-0", TripTransfer.Type.MINIMUM_TIME, 0));
        return builder;
    }

    /**
     * F runs S - Q at 07:55, reaching Q at 08:05; L runs W - Q - R - Q - E at 07:50, calling at Q at 08:00 and again at
     * 08:10, and reaching E at 08:20. From F to L at Q, a trip transfer takes 60 s; Q refuses transfers, or takes 600 s
     * to change, longer than the trip transfer.
     */
    private static RaptorAlgorithm changesToARouteCallingTwice(boolean refusing) {
        RaptorRouterBuilder builder = builder("S", "W", "Q", "R", "E");
        addRoute(builder, "F", List.of("S", "Q"), new int[]{0, 10}, 7 * 60 + 55);
        addRoute(builder, "L", List.of("W", "Q", "R", "Q", "E"), new int[]{0, 10, 15, 20, 30}, 7 * 60 + 50);
        if (refusing) {
            builder.refuseTransfers("Q", "Q");
        } else {
            builder.addTransfer("Q", "Q", 600);
        }
        builder.addTripTransfer(trips("Q", "F-0", "Q", "L-0", TripTransfer.Type.MINIMUM_TIME, 60));
        return builder.build();
    }

    /**
     * Q runs A - S at 08:50 and 09:50, setting down no one at S; R runs S - T at 09:00 and 10:00, picking up no one at
     * S; W runs S - U at 09:05; each trip reaches its last stop after 10 minutes. The vehicle of the Q of 08:50
     * continues as the R of 09:00, and that Q would change to W in no time, if it set down anyone at S.
     */
    private static RaptorAlgorithm inSeatWithoutDropOffOrPickUp() {
        RaptorRouterBuilder builder = builder("A", "S", "T", "U");
        builder.addRoute("Q", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("A", "S"));
        builder.addRoute("R", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("S", "T"));
        for (int i = 0; i < 2; i++) {
            addTripOfTwoStops(builder, "Q", "Q-" + i, List.of("A", "S"), (8 + i) * 60 + 50, true, false);
            addTripOfTwoStops(builder, "R", "R-" + i, List.of("S", "T"), (9 + i) * 60, false, true);
        }
        addRoute(builder, "W", List.of("S", "U"), new int[]{0, 10}, 9 * 60 + 5);
        builder.addTripTransfer(trips("S", "Q-0", "S", "R-0", TripTransfer.Type.IN_SEAT, 0));
        builder.addTripTransfer(trips("S", "Q-0", "S", "W-0", TripTransfer.Type.MINIMUM_TIME, 0));
        return builder.build();
    }

    /**
     * Adds a trip of two stops, leaving at the given minutes after the start of the day and reaching its last stop
     * after 10, which picks up passengers at its first stop and sets them down at its last as given.
     */
    private static void addTripOfTwoStops(RaptorRouterBuilder builder, String routeId, String tripId,
                                          List<String> stops, int start, boolean pickUp, boolean setDown) {
        builder.addTrip(tripId, routeId);
        builder.addStopTime(routeId, tripId, 0, stops.getFirst(), start * 60, start * 60, pickUp, true);
        builder.addStopTime(routeId, tripId, 1, stops.getLast(), (start + 10) * 60, (start + 10) * 60, true, setDown);
    }

    /**
     * F runs A - C - B - C, leaving A at 07:55 and ending at C at 08:10; X runs C - D at 08:09 and 08:10, reaching D
     * after 10; Y runs D - E at 08:25, reaching E at 08:35. C and D refuse transfers: the vehicle of F continues as the
     * X of 08:10 from where F ends, and only that X changes to Y, in no time.
     *
     * @param firstCall when F first calls at C, in minutes after the start of the day.
     * @param changes   whether F also changes to the X of 08:09 in no time, which leads no further.
     */
    private static RaptorAlgorithm linkedTripWhereARouteCallingTwiceEnds(int firstCall, boolean changes) {
        RaptorRouterBuilder builder = builder("A", "C", "B", "D", "E");
        List<String> stops = List.of("A", "C", "B", "C");
        int[] times = {7 * 60 + 55, firstCall, firstCall, 8 * 60 + 10};
        builder.addRoute("F", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, stops);
        builder.addTrip("F-0", "F");
        for (int i = 0; i < stops.size(); i++) {
            builder.addStopTime("F", "F-0", i, stops.get(i), times[i] * 60, times[i] * 60);
        }
        addRoute(builder, "X", List.of("C", "D"), new int[]{0, 10}, 8 * 60 + 9, 8 * 60 + 10);
        addRoute(builder, "Y", List.of("D", "E"), new int[]{0, 10}, 8 * 60 + 25);
        builder.refuseTransfers("C", "C");
        builder.refuseTransfers("D", "D");
        builder.addTripTransfer(trips("C", "F-0", "C", "X-1", TripTransfer.Type.IN_SEAT, 0));
        builder.addTripTransfer(trips("D", "X-1", "D", "Y-0", TripTransfer.Type.MINIMUM_TIME, 0));
        if (changes) {
            builder.addTripTransfer(trips("C", "F-0", "C", "X-0", TripTransfer.Type.MINIMUM_TIME, 0));
        }
        return builder.build();
    }

    private static void assertRidesTheLinkedTrip(List<Connection> connections) {
        assertEquals(1, connections.size());
        assertEquals(List.of("F-0", "X-1", "Y-0"), tripsOf(connections.getFirst()));
        assertEquals(at(7, 55), connections.getFirst().getDepartureTime());
        assertEquals(at(8, 35), connections.getFirst().getArrivalTime());
    }

    /**
     * Q runs A - P at 09:50, reaching P at 10:00; R runs B - D at 10:05, reaching D at 10:15, where it sets down no
     * one; Y runs D - E at 10:20, reaching E at 10:30 and picking up no one at D; each route runs on the days given,
     * counted from the reference day, or every day. Walking from P to B takes a minute. The vehicle of Q continues as R
     * at B, and that of R as Y at D, and else a rule of the routes Q and R of the type and duration given applies.
     */
    private static RaptorAlgorithm vehicleContinuingTwice(Map<String, Set<Integer>> serviceDays, TripTransfer.Type type,
                                                          int duration) {
        RaptorConfig raptorConfig = RaptorConfig.builder()
                .daysToScan(3)
                .maskProvider(new ServiceDaysMasker(serviceDays))
                .build();
        RaptorRouterBuilder builder = builder(raptorConfig, "A", "P", "B", "D", "E");
        addRoute(builder, "Q", List.of("A", "P"), new int[]{0, 10}, 9 * 60 + 50);
        builder.addRoute("R", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("B", "D"));
        builder.addRoute("Y", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("D", "E"));
        addTripOfTwoStops(builder, "R", "R-0", List.of("B", "D"), 10 * 60 + 5, true, false);
        addTripOfTwoStops(builder, "Y", "Y-0", List.of("D", "E"), 10 * 60 + 20, false, true);
        builder.addTransfer("P", "B", 60);
        builder.addTripTransfer(new TripTransfer("P", "Q", null, "B", "R", null, type, duration));
        builder.addTripTransfer(trips("P", "Q-0", "B", "R-0", TripTransfer.Type.IN_SEAT, 0));
        builder.addTripTransfer(trips("D", "R-0", "D", "Y-0", TripTransfer.Type.IN_SEAT, 0));
        return builder.build();
    }

    @Test
    void changesInACircle_endAsWithoutTheTripTransfers() {
        for (TripTransfer.Type type : new TripTransfer.Type[]{TripTransfer.Type.MINIMUM_TIME,
                TripTransfer.Type.IN_SEAT}) {
            RaptorAlgorithm withoutTripTransfers = changesInACircle(null);
            RaptorAlgorithm withTripTransfers = changesInACircle(type);
            List<Function<RaptorAlgorithm, OffsetDateTime>> queries = queriesInACircle();
            for (int i = 0; i < queries.size(); i++) {
                Function<RaptorAlgorithm, OffsetDateTime> query = queries.get(i);
                List<Integer> rounds = new ArrayList<>();
                List<OffsetDateTime> times = new ArrayList<>();
                assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                    try (RoundCounter counter = new RoundCounter()) {
                        times.add(query.apply(withoutTripTransfers));
                        rounds.add(counter.take());
                        times.add(query.apply(withTripTransfers));
                        rounds.add(counter.take());
                    }
                });
                String message = type + ", query " + i;
                assertEquals(times.getFirst(), times.getLast(), message);
                assertEquals(rounds.getFirst(), rounds.getLast(), message);
            }
        }
    }

    @Test
    void feedersOfDifferentTrips_changeEachToItsTrip() {
        for (boolean refusals : new boolean[]{true, false}) {
            RaptorAlgorithm raptor = feedersOfDifferentTrips(refusals);
            String message = refusals ? "refusals" : "minimum times";
            Duration window = Duration.ofMinutes(30);
            QueryConfig config = QueryConfig.defaults();

            List<Connection> connections = route(raptor, Map.of("S", at(7, 50)), "E", config);
            assertEquals(1, connections.size(), message);
            assertEquals(List.of("Q-0", "X-1", "Y-0"), tripsOf(connections.getFirst()), message);
            assertEquals(at(8, 40), connections.getFirst().getArrivalTime(), message);
            connections = raptor.connectionRangeQuery(Map.of("S", at(7, 30)), Map.of("E", 0), TimeType.DEPARTURE,
                    window, config);
            assertEquals(List.of("Q-0", "X-1", "Y-0"), tripsOf(connections.getFirst()), message);
            assertEquals(at(8, 40),
                    raptor.isolineQuery(Map.of("S", at(7, 50)), TimeType.DEPARTURE, config).get("E").getArrivalTime(),
                    message);
            assertEquals(at(8, 40), raptor.isolineRangeQuery(Map.of("S", at(7, 30)), TimeType.DEPARTURE, window, config)
                    .get("E")
                    .getArrivalTime(), message);

            connections = raptor.connectionQuery(Map.of("E", at(9, 0)), Map.of("S", 0), TimeType.ARRIVAL, config);
            assertEquals(List.of("Q-0", "X-1", "Y-0"), tripsOf(connections.getFirst()), message);
            connections = raptor.connectionRangeQuery(Map.of("E", at(9, 0)), Map.of("S", 0), TimeType.ARRIVAL, window,
                    config);
            assertEquals(List.of("Q-0", "X-1", "Y-0"), tripsOf(connections.getFirst()), message);
        }
    }

    @Test
    void feedersOfOneRoute_changeEachToItsTrip() {
        // F runs S - C at 08:00 and 08:04, reaching C after 8; X runs C - D at 08:09 and 08:13, reaching D after 5; Y
        // runs D - E at 08:19. Each F changes to the X after it and the X of 08:13 to Y, in no time, and no other trip
        // changes: from S at 08:00, only the later F leads to E
        for (boolean refusals : new boolean[]{true, false}) {
            RaptorRouterBuilder builder = builder("S", "C", "D", "E");
            addRoute(builder, "F", List.of("S", "C"), new int[]{0, 8}, 8 * 60, 8 * 60 + 4);
            addRoute(builder, "X", List.of("C", "D"), new int[]{0, 5}, 8 * 60 + 9, 8 * 60 + 13);
            addRoute(builder, "Y", List.of("D", "E"), new int[]{0, 4}, 8 * 60 + 19);
            for (String stop : List.of("C", "D")) {
                if (refusals) {
                    builder.refuseTransfers(stop, stop);
                } else {
                    builder.addTransfer(stop, stop, 600);
                }
            }
            builder.addTripTransfer(trips("C", "F-0", "C", "X-0", TripTransfer.Type.MINIMUM_TIME, 0));
            builder.addTripTransfer(trips("C", "F-1", "C", "X-1", TripTransfer.Type.MINIMUM_TIME, 0));
            builder.addTripTransfer(trips("D", "X-1", "D", "Y-0", TripTransfer.Type.MINIMUM_TIME, 0));
            RaptorAlgorithm raptor = builder.build();
            String message = refusals ? "refusals" : "minimum times";
            QueryConfig config = QueryConfig.defaults();

            for (int minute : new int[]{0, 4}) {
                List<Connection> connections = route(raptor, Map.of("S", at(8, minute)), "E", config);
                assertEquals(1, connections.size(), message);
                assertEquals(List.of("F-1", "X-1", "Y-0"), tripsOf(connections.getFirst()), message);
                assertEquals(at(8, 23), connections.getFirst().getArrivalTime(), message);
            }
            assertEquals(at(8, 23),
                    raptor.isolineQuery(Map.of("S", at(8, 0)), TimeType.DEPARTURE, config).get("E").getArrivalTime(),
                    message);
        }
    }

    @Test
    void feedersOfOneRoute_changeToEveryTripTheyMay() {
        // F runs S - C at 08:00 and 08:04, reaching C at 08:05 and 08:08; X runs C - D at 08:09 and 08:13, reaching D
        // after 5; Y runs D - E at 08:19. Both F change to the X of 08:09, only the later F to the X of 08:13 too,
        // which alone changes to Y: from S at 08:00, the later F leads to E though its first X is that of the earlier
        RaptorRouterBuilder builder = builder("S", "C", "D", "E");
        builder.addRoute("F", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("S", "C"));
        int[][] times = {{8 * 60, 8 * 60 + 5}, {8 * 60 + 4, 8 * 60 + 8}};
        for (int i = 0; i < times.length; i++) {
            builder.addTrip("F-" + i, "F");
            builder.addStopTime("F", "F-" + i, 0, "S", times[i][0] * 60, times[i][0] * 60);
            builder.addStopTime("F", "F-" + i, 1, "C", times[i][1] * 60, times[i][1] * 60);
        }
        addRoute(builder, "X", List.of("C", "D"), new int[]{0, 5}, 8 * 60 + 9, 8 * 60 + 13);
        addRoute(builder, "Y", List.of("D", "E"), new int[]{0, 4}, 8 * 60 + 19);
        builder.refuseTransfers("C", "C");
        builder.refuseTransfers("D", "D");
        builder.addTripTransfer(trips("C", "F-0", "C", "X-0", TripTransfer.Type.MINIMUM_TIME, 0));
        builder.addTripTransfer(trips("C", "F-1", "C", "X-0", TripTransfer.Type.MINIMUM_TIME, 0));
        builder.addTripTransfer(trips("C", "F-1", "C", "X-1", TripTransfer.Type.MINIMUM_TIME, 0));
        builder.addTripTransfer(trips("D", "X-1", "D", "Y-0", TripTransfer.Type.MINIMUM_TIME, 0));
        RaptorAlgorithm raptor = builder.build();

        for (int minute : new int[]{0, 4}) {
            List<Connection> connections = route(raptor, Map.of("S", at(8, minute)), "E", QueryConfig.defaults());
            assertEquals(1, connections.size());
            assertEquals(List.of("F-1", "X-1", "Y-0"), tripsOf(connections.getFirst()));
            assertEquals(at(8, 23), connections.getFirst().getArrivalTime());
        }
    }

    @Test
    void aFeederOfTheServiceDayBefore_doesNotHideAnEarlierOneOfTheDay() {
        // F runs S - C at 00:05 and at 24:12, reaching C after 6 and 8; X runs P - D at 00:15 and 00:25, reaching D
        // after 5; Y runs D - E at 00:23; all run every day. C to P is only walked by the routes F to X, in a minute,
        // and not from the F of 00:05 to the X of 00:25; the X of 00:15 changes to Y in a minute. After midnight, the
        // F of 24:12 of the day before is read before the F of 00:05, which alone is in time for the X of 00:15
        RaptorRouterBuilder builder = builder(RaptorConfig.builder().daysToScan(3).build(), "S", "C", "P", "D", "E");
        builder.addRoute("F", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("S", "C"));
        for (int[] trip : new int[][]{{0, 5, 11}, {1, 24 * 60 + 12, 24 * 60 + 20}}) {
            builder.addTrip("F-" + trip[0], "F");
            builder.addStopTime("F", "F-" + trip[0], 0, "S", trip[1] * 60, trip[1] * 60);
            builder.addStopTime("F", "F-" + trip[0], 1, "C", trip[2] * 60, trip[2] * 60);
        }
        addRoute(builder, "X", List.of("P", "D"), new int[]{0, 5}, 15, 25);
        addRoute(builder, "Y", List.of("D", "E"), new int[]{0, 5}, 23);
        builder.refuseTransfers("C", "P");
        builder.addTripTransfer(new TripTransfer("C", "F", null, "P", "X", null, TripTransfer.Type.MINIMUM_TIME, 60));
        builder.addTripTransfer(trips("C", "F-0", "P", "X-1", TripTransfer.Type.NOT_POSSIBLE, 0));
        builder.addTripTransfer(trips("D", "X-0", "D", "Y-0", TripTransfer.Type.MINIMUM_TIME, 60));
        RaptorAlgorithm raptor = builder.build();
        QueryConfig config = QueryConfig.defaults();

        List<Connection> connections = route(raptor, Map.of("S", at(24, 1)), "E", config);
        assertEquals(1, connections.size());
        assertEquals(List.of("F-0", "X-0", "Y-0"), tripsOf(connections.getFirst()));
        assertEquals(at(24, 28), connections.getFirst().getArrivalTime());
        assertEquals(at(24, 20),
                raptor.isolineQuery(Map.of("S", at(24, 1)), TimeType.DEPARTURE, config).get("D").getArrivalTime());
    }

    @Test
    void aTripOfTheServiceDayBeforeChangedTo_doesNotHideALaterOneOfTheDay_routingBackward() {
        // the mirror: Y runs E - D at 00:07, reaching D at 00:12; X runs D - P at 00:05 and 00:15, reaching P after 5;
        // F runs C - S at 00:15 and at 24:24, reaching S after 8 and 6. P to C is only walked by the routes X to F, in
        // a minute, and not from the X of 00:05 to the F of 24:24; Y changes to the X of 00:15 in a minute. Arriving
        // by 00:34, the F of 24:24 of the day before is read before the F of 00:15 of the day
        RaptorRouterBuilder builder = builder(RaptorConfig.builder().daysToScan(3).build(), "E", "D", "P", "C", "S");
        addRoute(builder, "Y", List.of("E", "D"), new int[]{0, 5}, 7);
        addRoute(builder, "X", List.of("D", "P"), new int[]{0, 5}, 5, 15);
        builder.addRoute("F", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("C", "S"));
        for (int[] trip : new int[][]{{0, 15, 23}, {1, 24 * 60 + 24, 24 * 60 + 30}}) {
            builder.addTrip("F-" + trip[0], "F");
            builder.addStopTime("F", "F-" + trip[0], 0, "C", trip[1] * 60, trip[1] * 60);
            builder.addStopTime("F", "F-" + trip[0], 1, "S", trip[2] * 60, trip[2] * 60);
        }
        builder.refuseTransfers("P", "C");
        builder.addTripTransfer(new TripTransfer("P", "X", null, "C", "F", null, TripTransfer.Type.MINIMUM_TIME, 60));
        builder.addTripTransfer(trips("P", "X-0", "C", "F-1", TripTransfer.Type.NOT_POSSIBLE, 0));
        builder.addTripTransfer(trips("D", "Y-0", "D", "X-1", TripTransfer.Type.MINIMUM_TIME, 60));
        RaptorAlgorithm raptor = builder.build();

        List<Connection> connections = raptor.connectionQuery(Map.of("S", at(24, 34)), Map.of("E", 0), TimeType.ARRIVAL,
                QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("Y-0", "X-1", "F-1"), tripsOf(connections.getFirst()));
        assertEquals(at(24, 7), connections.getFirst().getDepartureTime());
    }

    @Test
    void tripsOfARouteLeavingAtTheSameTime_areChangedToAsTheFasterOne() {
        // F runs S - C at 07:50 and 07:51, reaching C after 10; X runs C - E twice at 08:05, reaching E at 08:15 and at
        // 08:25. C refuses transfers, or the routes F to X do: the F of 07:50 changes to the slower X only, the F of
        // 07:51 to the faster one, which leaves no earlier but is the better trip to change to
        for (boolean fasterFirst : new boolean[]{true, false}) {
            for (boolean stopRefuses : new boolean[]{true, false}) {
                RaptorRouterBuilder builder = builder("S", "C", "E");
                addRoute(builder, "F", List.of("S", "C"), new int[]{0, 10}, 7 * 60 + 50, 7 * 60 + 51);
                builder.addRoute("X", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("C", "E"));
                String faster = fasterFirst ? "X-0" : "X-1";
                String slower = fasterFirst ? "X-1" : "X-0";
                for (String trip : List.of("X-0", "X-1")) {
                    int arrival = 8 * 60 + (trip.equals(faster) ? 15 : 25);
                    builder.addTrip(trip, "X");
                    builder.addStopTime("X", trip, 0, "C", (8 * 60 + 5) * 60, (8 * 60 + 5) * 60);
                    builder.addStopTime("X", trip, 1, "E", arrival * 60, arrival * 60);
                }
                if (stopRefuses) {
                    builder.refuseTransfers("C", "C");
                } else {
                    builder.addTripTransfer(
                            new TripTransfer("C", "F", null, "C", "X", null, TripTransfer.Type.NOT_POSSIBLE, 0));
                }
                builder.addTripTransfer(trips("C", "F-0", "C", slower, TripTransfer.Type.MINIMUM_TIME, 0));
                builder.addTripTransfer(trips("C", "F-1", "C", faster, TripTransfer.Type.MINIMUM_TIME, 0));
                RaptorAlgorithm raptor = builder.build();

                for (int minute : new int[]{50, 51}) {
                    List<Connection> connections = route(raptor, Map.of("S", at(7, minute)), "E",
                            QueryConfig.defaults());
                    assertEquals(1, connections.size());
                    assertEquals(List.of("F-1", faster), tripsOf(connections.getFirst()));
                    assertEquals(at(8, 15), connections.getFirst().getArrivalTime());
                }
            }
        }
    }

    @Test
    void tripsOfARouteArrivingAtTheSameTime_areChangedFromAsTheFasterOne_routingBackward() {
        // the mirror: X runs E - C at 07:35 and 07:45, both reaching C at 07:55; F runs C - S at 07:59 and 08:00,
        // reaching S after 10. C refuses transfers: the X of 07:35 changes to the F of 08:00 only, the X of 07:45 to
        // the F of 07:59, which arrives no later at C but leaves E later
        RaptorRouterBuilder builder = builder("E", "C", "S");
        builder.addRoute("X", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("E", "C"));
        for (int[] trip : new int[][]{{0, 7 * 60 + 35}, {1, 7 * 60 + 45}}) {
            builder.addTrip("X-" + trip[0], "X");
            builder.addStopTime("X", "X-" + trip[0], 0, "E", trip[1] * 60, trip[1] * 60);
            builder.addStopTime("X", "X-" + trip[0], 1, "C", (7 * 60 + 55) * 60, (7 * 60 + 55) * 60);
        }
        addRoute(builder, "F", List.of("C", "S"), new int[]{0, 10}, 7 * 60 + 59, 8 * 60);
        builder.refuseTransfers("C", "C");
        builder.addTripTransfer(trips("C", "X-0", "C", "F-1", TripTransfer.Type.MINIMUM_TIME, 0));
        builder.addTripTransfer(trips("C", "X-1", "C", "F-0", TripTransfer.Type.MINIMUM_TIME, 0));
        RaptorAlgorithm raptor = builder.build();

        for (int minute : new int[]{10, 9}) {
            List<Connection> connections = raptor.connectionQuery(Map.of("S", at(8, minute)), Map.of("E", 0),
                    TimeType.ARRIVAL, QueryConfig.defaults());
            assertEquals(1, connections.size());
            assertEquals(List.of("X-1", "F-0"), tripsOf(connections.getFirst()));
            assertEquals(at(7, 45), connections.getFirst().getDepartureTime());
        }
    }

    @Test
    void tripsOfARouteLeavingAtTheSameTime_areRiddenAsTheFasterOne() {
        // F runs S - C at 08:00, 08:01 and 08:02, reaching C after 5; X runs B - D twice at 08:10, reaching D at 08:15
        // and at 08:30; Y runs D - E at 08:18 and Z runs D - T at 08:20. The F change to one X or the other by walks of
        // their own from C to B, and only the faster X changes to Y in no time: both X are boarded at the same time,
        // and the faster one reaches D in time for Z, also where a longer walk boards the slower one too
        for (int maximumWalkDuration : new int[]{180, 89}) {
            RaptorRouterBuilder builder = builder("S", "C", "B", "D", "E", "T");
            addRoute(builder, "F", List.of("S", "C"), new int[]{0, 5}, 8 * 60, 8 * 60 + 1, 8 * 60 + 2);
            builder.addRoute("X", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("B", "D"));
            for (int[] trip : new int[][]{{0, 8 * 60 + 15}, {1, 8 * 60 + 30}}) {
                builder.addTrip("X-" + trip[0], "X");
                builder.addStopTime("X", "X-" + trip[0], 0, "B", (8 * 60 + 10) * 60, (8 * 60 + 10) * 60);
                builder.addStopTime("X", "X-" + trip[0], 1, "D", trip[1] * 60, trip[1] * 60);
            }
            addRoute(builder, "Y", List.of("D", "E"), new int[]{0, 5}, 8 * 60 + 18);
            addRoute(builder, "Z", List.of("D", "T"), new int[]{0, 5}, 8 * 60 + 20);
            builder.addTripTransfer(trips("C", "F-0", "B", "X-0", TripTransfer.Type.MINIMUM_TIME, 120));
            builder.addTripTransfer(trips("C", "F-0", "B", "X-1", TripTransfer.Type.MINIMUM_TIME, 180));
            builder.addTripTransfer(trips("C", "F-1", "B", "X-0", TripTransfer.Type.MINIMUM_TIME, 60));
            builder.addTripTransfer(trips("C", "F-2", "B", "X-1", TripTransfer.Type.MINIMUM_TIME, 90));
            builder.addTripTransfer(trips("D", "X-0", "D", "Y-0", TripTransfer.Type.MINIMUM_TIME, 0));
            RaptorAlgorithm raptor = builder.build();
            QueryConfig config = QueryConfig.builder()
                    .minimumTransferDuration(60)
                    .maximumWalkDuration(maximumWalkDuration)
                    .build();
            String message = "maximum walk duration " + maximumWalkDuration;

            Map<String, Connection> isolines = raptor.isolineQuery(Map.of("S", at(8, 0)), TimeType.DEPARTURE, config);
            assertEquals(at(8, 15), isolines.get("D").getArrivalTime(), message);
            assertEquals(at(8, 23), isolines.get("E").getArrivalTime(), message);
            assertEquals(at(8, 25), isolines.get("T").getArrivalTime(), message);
            assertEquals(at(8, 25), route(raptor, Map.of("S", at(8, 0)), "T", config).getFirst().getArrivalTime(),
                    message);
        }
    }

    @Test
    void feedersOfOneRoute_changeEachToItsTrip_routingBackward() {
        // the mirror: Y runs S - D at 08:00, reaching D after 4; X runs D - C at 08:05 and 08:09, reaching C after 5; F
        // runs C - E at 08:11 and 08:15, reaching E after 8. Each X changes to the F after it and Y to the X of 08:05:
        // arriving at E by 08:23, only the earlier F is reached from S
        RaptorRouterBuilder builder = builder("S", "D", "C", "E");
        addRoute(builder, "Y", List.of("S", "D"), new int[]{0, 4}, 8 * 60);
        addRoute(builder, "X", List.of("D", "C"), new int[]{0, 5}, 8 * 60 + 5, 8 * 60 + 9);
        addRoute(builder, "F", List.of("C", "E"), new int[]{0, 8}, 8 * 60 + 11, 8 * 60 + 15);
        builder.refuseTransfers("C", "C");
        builder.refuseTransfers("D", "D");
        builder.addTripTransfer(trips("D", "Y-0", "D", "X-0", TripTransfer.Type.MINIMUM_TIME, 0));
        builder.addTripTransfer(trips("C", "X-0", "C", "F-0", TripTransfer.Type.MINIMUM_TIME, 0));
        builder.addTripTransfer(trips("C", "X-1", "C", "F-1", TripTransfer.Type.MINIMUM_TIME, 0));
        RaptorAlgorithm raptor = builder.build();

        for (int minute : new int[]{19, 23}) {
            List<Connection> connections = raptor.connectionQuery(Map.of("E", at(8, minute)), Map.of("S", 0),
                    TimeType.ARRIVAL, QueryConfig.defaults());
            assertEquals(1, connections.size());
            assertEquals(List.of("Y-0", "X-0", "F-0"), tripsOf(connections.getFirst()));
            assertEquals(at(8, 0), connections.getFirst().getDepartureTime());
        }
    }

    @Test
    void feedersOfDifferentTrips_changeEachToItsTrip_routingBackward() {
        // the mirror: Y runs S - D at 08:00, reaching D after 10; X runs D - C at 08:30 and 08:45, reaching C after 10;
        // P and Q run C - E at 09:00. Only the X of 08:30 may change to Q and be changed to from Y, only that of 08:45
        // to P
        RaptorRouterBuilder builder = builder("S", "D", "C", "E");
        addRoute(builder, "Y", List.of("S", "D"), new int[]{0, 10}, 8 * 60);
        addRoute(builder, "X", List.of("D", "C"), new int[]{0, 10}, 8 * 60 + 30, 8 * 60 + 45);
        addRoute(builder, "P", List.of("C", "E"), new int[]{0, 10}, 9 * 60);
        addRoute(builder, "Q", List.of("C", "E"), new int[]{0, 10}, 9 * 60);
        builder.refuseTransfers("C", "C");
        builder.refuseTransfers("D", "D");
        builder.addTripTransfer(trips("C", "X-1", "C", "P-0", TripTransfer.Type.MINIMUM_TIME, 0));
        builder.addTripTransfer(trips("C", "X-0", "C", "Q-0", TripTransfer.Type.MINIMUM_TIME, 0));
        builder.addTripTransfer(trips("D", "Y-0", "D", "X-0", TripTransfer.Type.MINIMUM_TIME, 0));
        RaptorAlgorithm raptor = builder.build();

        List<Connection> connections = raptor.connectionQuery(Map.of("E", at(9, 10)), Map.of("S", 0), TimeType.ARRIVAL,
                QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("Y-0", "X-0", "Q-0"), tripsOf(connections.getFirst()));
        assertEquals(at(8, 0), raptor.isolineQuery(Map.of("E", at(9, 10)), TimeType.ARRIVAL, QueryConfig.defaults())
                .get("S")
                .getDepartureTime());
        connections = route(raptor, Map.of("S", at(8, 0)), "E", QueryConfig.defaults());
        assertEquals(List.of("Y-0", "X-0", "Q-0"), tripsOf(connections.getFirst()));
    }

    @Test
    void aLaterTripBoardedAlongATripTransferOnTheRoute_changesAsItMay() {
        // F runs S - B, reaching B at 08:06, before the X of 08:05 passes, but B refuses transfers, except from F to
        // the X of 08:10
        RaptorRouterBuilder builder = laterTripBoardedOnTheRoute("S", "C", "B", "D", "E");
        addRoute(builder, "F", List.of("S", "B"), new int[]{0, 16}, 7 * 60 + 50);
        builder.refuseTransfers("B", "B");
        builder.addTripTransfer(trips("B", "F-0", "B", "X-1", TripTransfer.Type.MINIMUM_TIME, 0));
        RaptorAlgorithm raptor = builder.build();

        List<Connection> connections = route(raptor, Map.of("S", at(7, 50)), "E", QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("F-0", "X-1", "Y-0"), tripsOf(connections.getFirst()));
        assertEquals(at(8, 40), connections.getFirst().getArrivalTime());
    }

    @Test
    void aLaterTripBoardedAtAStopOfTheRoute_changesAsItMay() {
        // F runs S - A, reaching A at 08:05, and walks to B in 240 s, after the X of 08:05 passes at 08:08 and in time
        // for the X of 08:10; at B, the X of 08:05 cannot change to it in 330 s
        RaptorRouterBuilder builder = laterTripBoardedOnTheRoute("S", "A", "C", "B", "D", "E");
        addRoute(builder, "F", List.of("S", "A"), new int[]{0, 15}, 7 * 60 + 50);
        builder.addTransfer("A", "B", 240);
        builder.addTransfer("B", "B", 330);
        RaptorAlgorithm raptor = builder.build();

        List<Connection> connections = route(raptor, Map.of("S", at(7, 50)), "E", QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("F-0", "X-1", "Y-0"), tripsOf(connections.getFirst()));
        assertEquals(at(8, 40), raptor.isolineQuery(Map.of("S", at(7, 50)), TimeType.DEPARTURE, QueryConfig.defaults())
                .get("E")
                .getArrivalTime());
    }

    @Test
    void aFirstTripBoardedAfterAWalk_changesAsItMay_overATimeWindow() {
        // X runs A - B - C at 08:00 and 08:10, reaching B after 2 and C after 10; Y runs C - D at 08:25, reaching D
        // after 10; C refuses transfers, except from the X of 08:10 to Y. From A at 08:00, the X of 08:00 leaves in a
        // window of 5 minutes, and the X of 08:10 at B after walking there in 8, but not that of 08:10 at A
        RaptorRouterBuilder builder = builder("A", "B", "C", "D");
        addRoute(builder, "X", List.of("A", "B", "C"), new int[]{0, 2, 10}, 8 * 60, 8 * 60 + 10);
        addRoute(builder, "Y", List.of("C", "D"), new int[]{0, 10}, 8 * 60 + 25);
        builder.addTransfer("A", "B", 480);
        builder.refuseTransfers("C", "C");
        builder.addTripTransfer(trips("C", "X-1", "C", "Y-0", TripTransfer.Type.MINIMUM_TIME, 0));
        RaptorAlgorithm raptor = builder.build();

        Connection isoline = raptor.isolineRangeQuery(Map.of("A", at(8, 0)), TimeType.DEPARTURE, Duration.ofMinutes(5),
                QueryConfig.defaults()).get("D");
        assertEquals(List.of("X-1", "Y-0"), tripsOf(isoline));
        assertEquals(at(8, 35), isoline.getArrivalTime());
    }

    @Test
    void aRouteCallingTwiceWhereItIsChangedTo_isBoardedAtTheCallReachedInTime() {
        for (boolean refusing : new boolean[]{true, false}) {
            RaptorAlgorithm raptor = changesToARouteCallingTwice(refusing);
            String message = refusing ? "refusing" : "longer at the stop";

            List<Connection> connections = route(raptor, Map.of("S", at(7, 55)), "E", QueryConfig.defaults());
            assertEquals(1, connections.size(), message);
            assertEquals(List.of("F-0", "L-0"), tripsOf(connections.getFirst()), message);
            assertEquals(at(8, 10), connections.getFirst().getRouteLegs().getLast().getDepartureTime(), message);
            assertEquals(at(8, 20), connections.getFirst().getArrivalTime(), message);
            connections = raptor.connectionRangeQuery(Map.of("S", at(7, 50)), Map.of("E", 0), TimeType.DEPARTURE,
                    Duration.ofMinutes(10), QueryConfig.defaults());
            assertEquals(List.of("F-0", "L-0"), tripsOf(connections.getFirst()), message);
            assertEquals(at(8, 20),
                    raptor.isolineQuery(Map.of("S", at(7, 55)), TimeType.DEPARTURE, QueryConfig.defaults())
                            .get("E")
                            .getArrivalTime(), message);

            connections = raptor.connectionQuery(Map.of("E", at(8, 30)), Map.of("S", 0), TimeType.ARRIVAL,
                    QueryConfig.defaults());
            assertEquals(List.of("F-0", "L-0"), tripsOf(connections.getFirst()), message);
        }
    }

    @Test
    void aRouteCallingTwiceWhereItChangesToAnother_isLeftAtTheCallInTime_routingBackward() {
        // L runs W - Q - R - Q - Z at 07:40, calling at Q at 07:50 and again at 08:10; G runs Q - E at 08:05, reaching
        // E after 10. From L to G at Q, a trip transfer takes 60 s; Q refuses transfers, or takes 1200 s to change
        for (boolean refusing : new boolean[]{true, false}) {
            RaptorRouterBuilder builder = builder("W", "Q", "R", "Z", "E");
            addRoute(builder, "L", List.of("W", "Q", "R", "Q", "Z"), new int[]{0, 10, 15, 30, 40}, 7 * 60 + 40);
            addRoute(builder, "G", List.of("Q", "E"), new int[]{0, 10}, 8 * 60 + 5);
            if (refusing) {
                builder.refuseTransfers("Q", "Q");
            } else {
                builder.addTransfer("Q", "Q", 1200);
            }
            builder.addTripTransfer(trips("Q", "L-0", "Q", "G-0", TripTransfer.Type.MINIMUM_TIME, 60));
            RaptorAlgorithm raptor = builder.build();
            String message = refusing ? "refusing" : "longer at the stop";

            List<Connection> connections = raptor.connectionQuery(Map.of("E", at(8, 30)), Map.of("W", 0),
                    TimeType.ARRIVAL, QueryConfig.defaults());
            assertEquals(1, connections.size(), message);
            assertEquals(List.of("L-0", "G-0"), tripsOf(connections.getFirst()), message);
            assertEquals(at(7, 50), connections.getFirst().getRouteLegs().getFirst().getArrivalTime(), message);
            connections = raptor.connectionRangeQuery(Map.of("E", at(8, 20)), Map.of("W", 0), TimeType.ARRIVAL,
                    Duration.ofMinutes(10), QueryConfig.defaults());
            assertEquals(List.of("L-0", "G-0"), tripsOf(connections.getFirst()), message);
            assertEquals(at(7, 40),
                    raptor.isolineQuery(Map.of("E", at(8, 30)), TimeType.ARRIVAL, QueryConfig.defaults())
                            .get("W")
                            .getDepartureTime(), message);

            connections = route(raptor, Map.of("W", at(7, 40)), "E", QueryConfig.defaults());
            assertEquals(List.of("L-0", "G-0"), tripsOf(connections.getFirst()), message);
        }
    }

    @Test
    void onlyTheTripsATripTransferNames_change() {
        RaptorAlgorithm raptor = everyOtherTripChanges();

        List<Connection> connections = route(raptor, Map.of("A", at(8, 0)), "D", QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("X-1", "Y-0"), tripsOf(connections.getFirst()));
        assertEquals(at(8, 30), connections.getFirst().getDepartureTime());
        assertEquals(at(8, 50), connections.getFirst().getArrivalTime());
    }

    @Test
    void onlyTheTripsATripTransferNames_change_routingBackward() {
        RaptorAlgorithm raptor = everyOtherTripChanges();

        List<Connection> connections = raptor.connectionQuery(Map.of("D", at(10, 0)), Map.of("A", 0), TimeType.ARRIVAL,
                QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("X-3", "Y-1"), tripsOf(connections.getFirst()));
        assertEquals(at(9, 30), connections.getFirst().getDepartureTime());
    }

    @Test
    void onlyTheTripsATripTransferNames_change_overATimeWindow() {
        RaptorAlgorithm raptor = everyOtherTripChanges();

        List<Connection> connections = raptor.connectionRangeQuery(Map.of("A", at(8, 0)), Map.of("D", 0),
                TimeType.DEPARTURE, Duration.ofHours(2), QueryConfig.defaults());
        assertEquals(2, connections.size());
        assertEquals(List.of("X-1", "Y-0"), tripsOf(connections.get(0)));
        assertEquals(List.of("X-3", "Y-1"), tripsOf(connections.get(1)));

        Map<String, Connection> isolines = raptor.isolineQuery(Map.of("A", at(8, 0)), TimeType.DEPARTURE,
                QueryConfig.defaults());
        assertEquals(at(8, 50), isolines.get("D").getArrivalTime());
        assertEquals(at(8, 10), isolines.get("C").getArrivalTime());
    }

    @Test
    void aRouteCallingTwiceWhereItChanges_changesAtItsFirstCall_inEveryPassOfATimeWindow() {
        RaptorAlgorithm raptor = routeCallingTwiceWhereItChanges("Y-0", "Y-1");

        // a pass for each trip of F: both ride the same trip of L past C twice
        List<Connection> connections = raptor.connectionRangeQuery(Map.of("S", at(7, 40)), Map.of("E", 0),
                TimeType.DEPARTURE, Duration.ofMinutes(10), QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("F-1", "L-0", "Y-0"), tripsOf(connections.getFirst()));
        assertEquals(at(7, 45), connections.getFirst().getDepartureTime());
        assertEquals(at(8, 25), connections.getFirst().getArrivalTime());

        Map<String, Connection> isolines = raptor.isolineRangeQuery(Map.of("S", at(7, 40)), TimeType.DEPARTURE,
                Duration.ofMinutes(10), QueryConfig.defaults());
        assertEquals(List.of("F-1", "L-0", "Y-0"), tripsOf(isolines.get("E")));
        assertEquals(at(8, 25), isolines.get("E").getArrivalTime());
    }

    @Test
    void aRouteCallingTwiceWhereItChanges_changesToTheTripItsTripTransferNames_inEveryPassOfATimeWindow() {
        RaptorAlgorithm raptor = routeCallingTwiceWhereItChanges("Y-1");

        List<Connection> connections = raptor.connectionRangeQuery(Map.of("S", at(7, 40)), Map.of("E", 0),
                TimeType.DEPARTURE, Duration.ofMinutes(10), QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("F-1", "L-0", "Y-1"), tripsOf(connections.getFirst()));
        assertEquals(at(7, 45), connections.getFirst().getDepartureTime());
        assertEquals(at(8, 45), connections.getFirst().getArrivalTime());

        // as the query at each departure of the window answers
        for (int minute : new int[]{40, 45}) {
            List<Connection> atDeparture = route(raptor, Map.of("S", at(7, minute)), "E", QueryConfig.defaults());
            assertEquals(1, atDeparture.size());
            assertEquals(List.of(minute == 40 ? "F-0" : "F-1", "L-0", "Y-1"), tripsOf(atDeparture.getFirst()));
            assertEquals(at(8, 45), atDeparture.getFirst().getArrivalTime());
        }
    }

    @Test
    void aTripOfTheNextServiceDay_changesByItsTripTransfer() {
        // X runs A - C at 00:10 and 23:40, Y runs C - D at 00:30, every day; C refuses transfers, except from the X of
        // 00:10 to Y: from A at 23:35, the X of 23:40 cannot change at C, but the X of 00:10 of the next day can
        RaptorRouterBuilder builder = builder(RaptorConfig.builder().daysToScan(3).build(), "A", "C", "D");
        addRoute(builder, "X", List.of("A", "C"), new int[]{0, 10}, 10, 23 * 60 + 40);
        addRoute(builder, "Y", List.of("C", "D"), new int[]{0, 10}, 30);
        builder.refuseTransfers("C", "C");
        builder.addTripTransfer(trips("C", "X-0", "C", "Y-0", TripTransfer.Type.MINIMUM_TIME, 0));
        RaptorAlgorithm raptor = builder.build();

        List<Connection> connections = route(raptor, Map.of("A", at(23, 35)), "D", QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("X-0", "Y-0"), tripsOf(connections.getFirst()));
        assertEquals(at(24, 10), connections.getFirst().getDepartureTime());
        assertEquals(at(24, 40), connections.getFirst().getArrivalTime());
    }

    @Test
    void aTripOfThePreviousServiceDay_changesByItsTripTransfer_routingBackward() {
        // X runs A - C at 23:30, Y runs C - D at 00:05 and 23:45, every day; C refuses transfers, except from X to the Y
        // of 23:45: arriving at D by 00:20, the Y of 00:05 cannot be changed to at C, but the Y of 23:45 of the day
        // before can
        RaptorRouterBuilder builder = builder(RaptorConfig.builder().daysToScan(3).build(), "A", "C", "D");
        addRoute(builder, "X", List.of("A", "C"), new int[]{0, 10}, 23 * 60 + 30);
        addRoute(builder, "Y", List.of("C", "D"), new int[]{0, 10}, 5, 23 * 60 + 45);
        builder.refuseTransfers("C", "C");
        builder.addTripTransfer(trips("C", "X-0", "C", "Y-1", TripTransfer.Type.MINIMUM_TIME, 0));
        RaptorAlgorithm raptor = builder.build();

        List<Connection> connections = raptor.connectionQuery(Map.of("D", at(0, 20)), Map.of("A", 0), TimeType.ARRIVAL,
                QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("X-0", "Y-1"), tripsOf(connections.getFirst()));
        assertEquals(at(-1, 30), connections.getFirst().getDepartureTime());
        assertEquals(at(-1, 55), connections.getFirst().getArrivalTime());
    }

    @Test
    void aTripBoardedAlongATripTransfer_leadsToNoLaterTripTheTransferRefuses() {
        // P may change to the X of 08:05 only, which may not change to Y: the X of 08:10 is not reached
        RaptorAlgorithm raptor = changesAlongTwoTripTransfers(false);

        assertTrue(route(raptor, Map.of("A", at(7, 50)), "E", QueryConfig.defaults()).isEmpty());
        assertTrue(
                raptor.connectionQuery(Map.of("E", at(8, 40)), Map.of("A", 0), TimeType.ARRIVAL, QueryConfig.defaults())
                        .isEmpty());
    }

    @Test
    void aTripBoardedAlongATripTransfer_leadsToALaterTripTheTransferAllows() {
        RaptorAlgorithm raptor = changesAlongTwoTripTransfers(true);

        List<Connection> connections = route(raptor, Map.of("A", at(7, 50)), "E", QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("P-0", "X-1", "Y-0"), tripsOf(connections.getFirst()));
        assertEquals(at(8, 35), connections.getFirst().getArrivalTime());

        connections = raptor.connectionQuery(Map.of("E", at(8, 40)), Map.of("A", 0), TimeType.ARRIVAL,
                QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("P-0", "X-1", "Y-0"), tripsOf(connections.getFirst()));
    }

    @Test
    void aTripTransferLongerThanTheStop_doesNotHideAnotherRoute() {
        // Q1 reaches S at 08:00 and Q2 at 08:02, R leaves at 08:05; S takes 120 s to change, but from Q1 to R an hour:
        // the earlier arrival of Q1 must not hide that of Q2, which makes it
        RaptorRouterBuilder builder = builder("A", "B", "S", "T");
        addRoute(builder, "Q1", List.of("A", "S"), new int[]{0, 10}, 7 * 60 + 50);
        addRoute(builder, "Q2", List.of("B", "S"), new int[]{0, 12}, 7 * 60 + 50);
        addRoute(builder, "R", List.of("S", "T"), new int[]{0, 10}, 8 * 60 + 5, 9 * 60 + 5);
        builder.addTripTransfer(
                new TripTransfer("S", "Q1", null, "S", "R", null, TripTransfer.Type.MINIMUM_TIME, 3600));
        RaptorAlgorithm raptor = builder.build();

        List<Connection> connections = route(raptor, Map.of("A", at(7, 45), "B", at(7, 45)), "T",
                QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("Q2-0", "R-0"), tripsOf(connections.getFirst()));

        // from A alone, Q1 changes to the R an hour later
        connections = route(raptor, Map.of("A", at(7, 45)), "T", QueryConfig.defaults());
        assertEquals(List.of("Q1-0", "R-1"), tripsOf(connections.getFirst()));
    }

    @Test
    void aTripTransferShorterThanTheWalk_changesBetweenStops() {
        // a reaches platform P4 at 09:05 and b leaves platform P5 at 09:08; the walk takes 240 s, but from a to b 180 s
        RaptorRouterBuilder builder = builder("A", "P4", "P5", "T");
        addRoute(builder, "Q", List.of("A", "P4"), new int[]{0, 5}, 9 * 60);
        addRoute(builder, "R", List.of("P5", "T"), new int[]{0, 10}, 9 * 60 + 8, 9 * 60 + 38);
        builder.addTransfer("P4", "P5", 240);
        builder.addTripTransfer(trips("P4", "Q-0", "P5", "R-0", TripTransfer.Type.MINIMUM_TIME, 180));
        RaptorAlgorithm raptor = builder.build();

        List<Connection> connections = route(raptor, Map.of("A", at(9, 0)), "T", QueryConfig.defaults());
        assertEquals(1, connections.size());
        Connection connection = connections.getFirst();
        assertEquals(List.of("Q-0", "R-0"), tripsOf(connection));
        assertEquals(1, connection.getWalkTransfers().size());
        assertEquals(at(9, 18), connection.getArrivalTime());

        // routing backward, the same change
        connections = raptor.connectionQuery(Map.of("T", at(9, 20)), Map.of("A", 0), TimeType.ARRIVAL,
                QueryConfig.defaults());
        assertEquals(List.of("Q-0", "R-0"), tripsOf(connections.getFirst()));

        // another trip of Q, without a trip transfer, walks in 240 s
        Map<String, Connection> isolines = raptor.isolineQuery(Map.of("A", at(9, 0)), TimeType.DEPARTURE,
                QueryConfig.defaults());
        assertEquals(at(9, 18), isolines.get("T").getArrivalTime());

        // a query that walks at most 120 s takes neither
        QueryConfig shortWalks = QueryConfig.builder().maximumWalkDuration(120).build();
        assertTrue(route(raptor, Map.of("A", at(9, 0)), "T", shortWalks).isEmpty());
    }

    @Test
    void anInSeatTransferBetweenTwoStops_isNoWalk() {
        // the vehicle of trip a, reaching P4 at 09:05, continues as trip b, leaving P5 at 09:05; walking takes 240 s
        RaptorRouterBuilder builder = builder("A", "P4", "P5", "T");
        addRoute(builder, "Q", List.of("A", "P4"), new int[]{0, 5}, 9 * 60);
        addRoute(builder, "R", List.of("P5", "T"), new int[]{0, 10}, 9 * 60 + 5);
        builder.addTransfer("P4", "P5", 240);
        builder.addTripTransfer(trips("P4", "Q-0", "P5", "R-0", TripTransfer.Type.IN_SEAT, 0));
        RaptorAlgorithm raptor = builder.build();

        List<Connection> connections = new ArrayList<>(
                route(raptor, Map.of("A", at(9, 0)), "T", QueryConfig.defaults()));
        connections.addAll(raptor.connectionQuery(Map.of("T", at(9, 15)), Map.of("A", 0), TimeType.ARRIVAL,
                QueryConfig.defaults()));
        connections.addAll(raptor.connectionRangeQuery(Map.of("A", at(9, 0)), Map.of("T", 0), TimeType.DEPARTURE,
                Duration.ofMinutes(5), QueryConfig.defaults()));
        connections.add(
                raptor.isolineQuery(Map.of("A", at(9, 0)), TimeType.DEPARTURE, QueryConfig.defaults()).get("T"));
        assertEquals(4, connections.size());
        for (Connection connection : connections) {
            assertEquals(List.of("A-P4", "P5-T"),
                    connection.getLegs().stream().map(leg -> leg.getFromStopId() + "-" + leg.getToStopId()).toList());
            assertEquals(List.of("Q-0", "R-0"), tripsOf(connection));
            assertTrue(connection.getWalkTransfers().isEmpty());
            assertEquals(at(9, 15), connection.getArrivalTime());
        }
    }

    @Test
    void aWalkFromAnArrivalWithTripTransfers_boardsOtherRoutesAsTheWalkAllows() {
        // from trip a at P4, the trip transfer to R at P5 takes an hour, but the walk to P5 still boards R2 after 240 s
        RaptorRouterBuilder builder = builder("A", "P4", "P5", "T", "U");
        addRoute(builder, "Q", List.of("A", "P4"), new int[]{0, 5}, 9 * 60);
        addRoute(builder, "R", List.of("P5", "T"), new int[]{0, 10}, 9 * 60 + 10);
        addRoute(builder, "R2", List.of("P5", "U"), new int[]{0, 10}, 9 * 60 + 10);
        builder.addTransfer("P4", "P5", 240);
        builder.addTripTransfer(trips("P4", "Q-0", "P5", "R-0", TripTransfer.Type.MINIMUM_TIME, 3600));
        RaptorAlgorithm raptor = builder.build();

        assertTrue(route(raptor, Map.of("A", at(9, 0)), "T", QueryConfig.defaults()).isEmpty());
        List<Connection> connections = route(raptor, Map.of("A", at(9, 0)), "U", QueryConfig.defaults());
        assertEquals(List.of("Q-0", "R2-0"), tripsOf(connections.getFirst()));
    }

    @Test
    void anInSeatTransfer_takesNoTimeAndNoMinimumTransferDuration() {
        // trip a ends at S at 09:00, where trip b starts at 09:00; S takes 120 s to change, and the query asks for 300 s
        RaptorRouterBuilder builder = builder("A", "S", "T");
        addRoute(builder, "Q", List.of("A", "S"), new int[]{0, 10}, 8 * 60 + 50);
        addRoute(builder, "R", List.of("S", "T"), new int[]{0, 10}, 9 * 60, 10 * 60);
        builder.addTripTransfer(trips("S", "Q-0", "S", "R-0", TripTransfer.Type.IN_SEAT, 0));
        RaptorAlgorithm raptor = builder.build();

        QueryConfig config = QueryConfig.builder().minimumTransferDuration(300).build();
        List<Connection> connections = route(raptor, Map.of("A", at(8, 50)), "T", config);
        assertEquals(List.of("Q-0", "R-0"), tripsOf(connections.getFirst()));
        assertEquals(at(9, 10), connections.getFirst().getArrivalTime());
    }

    @Test
    void anInSeatTransfer_needsNoDropOffOrPickUpAtTheStop() {
        RaptorAlgorithm raptor = inSeatWithoutDropOffOrPickUp();

        List<Connection> connections = route(raptor, Map.of("A", at(8, 50)), "T", QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("Q-0", "R-0"), tripsOf(connections.getFirst()));
        assertEquals(at(9, 10), connections.getFirst().getArrivalTime());

        connections = raptor.connectionQuery(Map.of("T", at(9, 10)), Map.of("A", 0), TimeType.ARRIVAL,
                QueryConfig.defaults());
        assertEquals(1, connections.size());
        assertEquals(List.of("Q-0", "R-0"), tripsOf(connections.getFirst()));
        assertEquals(at(8, 50), connections.getFirst().getDepartureTime());

        connections = raptor.connectionRangeQuery(Map.of("A", at(8, 0)), Map.of("T", 0), TimeType.DEPARTURE,
                Duration.ofHours(2), QueryConfig.defaults());
        assertEquals(List.of(List.of("Q-0", "R-0")),
                connections.stream().map(RaptorRouterTripTransferTest::tripsOf).toList());
    }

    @Test
    void anInSeatTransfer_letsNoOneLeaveOrBoardWhereTheTripsSetDownOrPickUpNoOne() {
        RaptorAlgorithm raptor = inSeatWithoutDropOffOrPickUp();

        // Q sets down no one at S, to stay there or change to W, and R picks up no one there
        Map<String, Connection> isolines = raptor.isolineQuery(Map.of("A", at(8, 50)), TimeType.DEPARTURE,
                QueryConfig.defaults());
        assertEquals(List.of("Q-0", "R-0"), tripsOf(isolines.get("T")));
        assertFalse(isolines.containsKey("S"));
        assertFalse(isolines.containsKey("U"));
        assertTrue(route(raptor, Map.of("S", at(8, 55)), "T", QueryConfig.defaults()).isEmpty());
        // the Q of 09:50 does not continue as the R of 10:00
        assertTrue(route(raptor, Map.of("A", at(9, 50)), "T", QueryConfig.defaults()).isEmpty());

        // routing backward, the same
        isolines = raptor.isolineQuery(Map.of("T", at(9, 10)), TimeType.ARRIVAL, QueryConfig.defaults());
        assertEquals(List.of("Q-0", "R-0"), tripsOf(isolines.get("A")));
        assertFalse(isolines.containsKey("S"));
        assertTrue(
                raptor.connectionQuery(Map.of("U", at(9, 15)), Map.of("A", 0), TimeType.ARRIVAL, QueryConfig.defaults())
                        .isEmpty());
        // the R of 10:00 does not continue the Q of 09:50, so arriving by 10:10 the rider takes the trips before
        assertEquals(List.of("Q-0", "R-0"),
                tripsOf(raptor.connectionQuery(Map.of("T", at(10, 10)), Map.of("A", 0), TimeType.ARRIVAL,
                        QueryConfig.defaults()).getFirst()));
    }

    @Test
    void anInSeatTransfer_continuesAsTheTripOfItsServiceDay() {
        // Q runs A - S at 00:30, reaching S at 00:40, and R runs S - T at 24:55 of the same service day, every day:
        // the vehicle of Q continues as the R of its own service day, a day later, not as the R of the service day
        // before, which leaves S fifteen minutes after Q arrives
        RaptorRouterBuilder builder = builder(RaptorConfig.builder().daysToScan(3).build(), "A", "S", "T");
        builder.addRoute("Q", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("A", "S"));
        builder.addRoute("R", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("S", "T"));
        addTripOfTwoStops(builder, "Q", "Q-0", List.of("A", "S"), 30, true, false);
        addTripOfTwoStops(builder, "R", "R-0", List.of("S", "T"), 24 * 60 + 55, false, true);
        builder.addTripTransfer(trips("S", "Q-0", "S", "R-0", TripTransfer.Type.IN_SEAT, 0));
        RaptorAlgorithm raptor = builder.build();
        QueryConfig config = QueryConfig.defaults();

        Connection connection = route(raptor, Map.of("A", at(0, 20)), "T", config).getFirst();
        assertEquals(List.of("Q-0", "R-0"), tripsOf(connection));
        assertEquals(at(0, 30), connection.getDepartureTime());
        assertEquals(at(24 + 1, 5), connection.getArrivalTime());

        connection = raptor.connectionQuery(Map.of("T", at(24 + 1, 10)), Map.of("A", 0), TimeType.ARRIVAL, config)
                .getFirst();
        assertEquals(at(0, 30), connection.getDepartureTime());
        assertEquals(at(24 + 1, 5), connection.getArrivalTime());
    }

    @Test
    void anInSeatTransfer_continuesAsTheTripOfTheNextServiceDayThatLeavesEarlier() {
        // Q runs A - S at 23:45, reaching S at 23:55, and R runs S - T at 00:05, every day: the vehicle of Q continues
        // as the R of the next service day
        RaptorRouterBuilder builder = builder(RaptorConfig.builder().daysToScan(3).build(), "A", "S", "T");
        builder.addRoute("Q", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("A", "S"));
        builder.addRoute("R", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("S", "T"));
        addTripOfTwoStops(builder, "Q", "Q-0", List.of("A", "S"), 23 * 60 + 45, true, false);
        addTripOfTwoStops(builder, "R", "R-0", List.of("S", "T"), 5, false, true);
        builder.addTripTransfer(trips("S", "Q-0", "S", "R-0", TripTransfer.Type.IN_SEAT, 0));
        RaptorAlgorithm raptor = builder.build();
        QueryConfig config = QueryConfig.defaults();

        Connection connection = route(raptor, Map.of("A", at(23, 40)), "T", config).getFirst();
        assertEquals(List.of("Q-0", "R-0"), tripsOf(connection));
        assertEquals(at(24, 15), connection.getArrivalTime());

        connection = raptor.connectionQuery(Map.of("T", at(24, 20)), Map.of("A", 0), TimeType.ARRIVAL, config)
                .getFirst();
        assertEquals(at(23, 45), connection.getDepartureTime());
    }

    @Test
    void anInSeatTransfer_continuesAtTheFirstCallOfARouteCallingTwice() {
        // Q runs A - S at 08:00, reaching S at 08:10, where it sets down no one; L runs S - Y - S - T, leaving S at
        // 08:11 and, a day later, at 08:10:30, picking up no one at S; both run every day. The vehicle of Q continues
        // as the L of its service day from its first call, not as the L of the day before at its second call, which
        // leaves S half a minute after Q arrives
        RaptorRouterBuilder builder = builder(RaptorConfig.builder().daysToScan(3).build(), "A", "S", "Y", "T");
        builder.addRoute("Q", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("A", "S"));
        addTripOfTwoStops(builder, "Q", "Q-0", List.of("A", "S"), 8 * 60, true, false);
        List<String> stops = List.of("S", "Y", "S", "T");
        builder.addRoute("L", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, stops);
        builder.addTrip("L-0", "L");
        int day = 24 * 3600;
        int[] times = {8 * 3600 + 11 * 60, 8 * 3600 + 15 * 60, day + 8 * 3600 + 630, day + 8 * 3600 + 675};
        for (int i = 0; i < times.length; i++) {
            builder.addStopTime("L", "L-0", i, stops.get(i), times[i], times[i], i % 2 == 1, i % 2 == 1);
        }
        builder.addTripTransfer(trips("S", "Q-0", "S", "L-0", TripTransfer.Type.IN_SEAT, 0));
        RaptorAlgorithm raptor = builder.build();
        QueryConfig config = QueryConfig.defaults();
        OffsetDateTime arrival = at(24 + 8, 11).plusSeconds(15);

        List<Connection> connections = route(raptor, Map.of("A", at(8, 0)), "T", config);
        assertEquals(1, connections.size());
        assertEquals(at(8, 11), connections.getFirst().getRouteLegs().getLast().getDepartureTime());
        assertEquals(arrival, connections.getFirst().getArrivalTime());

        connections = raptor.connectionQuery(Map.of("T", arrival), Map.of("A", 0), TimeType.ARRIVAL, config);
        assertEquals(1, connections.size());
        assertEquals(at(8, 0), connections.getFirst().getDepartureTime());
        assertEquals(at(8, 11), connections.getFirst().getRouteLegs().getLast().getDepartureTime());
    }

    @Test
    void aLaterTripBoardedAlongATripTransferBetweenStops_walksAsItsOwnRuleTells() {
        // P runs S - C, reaching C at 08:00; X runs B - D at 08:01 and 08:07, reaching D after 10; Y runs D - E at
        // 08:18. The vehicle of P continues as the X of 08:01, which may not change to Y; P changes to the X of 08:07
        // in six minutes, and that X to Y in no time: the walk from C to B is shown, also where the search rides the
        // X of 08:01 first
        RaptorRouterBuilder builder = builder("S", "C", "B", "D", "E");
        addRoute(builder, "P", List.of("S", "C"), new int[]{0, 10}, 7 * 60 + 50);
        addRoute(builder, "X", List.of("B", "D"), new int[]{0, 10}, 8 * 60 + 1, 8 * 60 + 7);
        addRoute(builder, "Y", List.of("D", "E"), new int[]{0, 10}, 8 * 60 + 18);
        builder.addTransfer("C", "B", 60);
        builder.addTripTransfer(trips("C", "P-0", "B", "X-0", TripTransfer.Type.IN_SEAT, 0));
        builder.addTripTransfer(trips("C", "P-0", "B", "X-1", TripTransfer.Type.MINIMUM_TIME, 360));
        builder.addTripTransfer(trips("D", "X-0", "D", "Y-0", TripTransfer.Type.NOT_POSSIBLE, 0));
        builder.addTripTransfer(trips("D", "X-1", "D", "Y-0", TripTransfer.Type.MINIMUM_TIME, 0));
        RaptorAlgorithm raptor = builder.build();
        QueryConfig config = QueryConfig.defaults();

        List<Connection> forward = route(raptor, Map.of("S", at(7, 50)), "E", config);
        List<Connection> backward = raptor.connectionQuery(Map.of("E", at(8, 28)), Map.of("S", 0), TimeType.ARRIVAL,
                config);
        Connection isoline = raptor.isolineQuery(Map.of("S", at(7, 50)), TimeType.DEPARTURE, config).get("E");

        for (Connection connection : List.of(forward.getFirst(), backward.getFirst(), isoline)) {
            assertEquals(List.of("P-0", "X-1", "Y-0"), tripsOf(connection));
            List<Leg> legs = connection.getLegs();
            assertEquals(4, legs.size());
            assertEquals(Leg.Type.WALK_TRANSFER, legs.get(1).getType());
            assertEquals("C", legs.get(1).getFromStopId());
            assertEquals("B", legs.get(1).getToStopId());
            assertEquals(Duration.ofMinutes(6),
                    Duration.between(legs.get(1).getDepartureTime(), legs.get(1).getArrivalTime()));
        }
        // the vehicle itself continues to D without a walk
        assertEquals(2, route(raptor, Map.of("S", at(7, 50)), "D", config).getFirst().getLegs().size());
    }

    @Test
    void anInSeatTransfer_continuesFromTheLastCallOfATripToTheFirstCallOfTheNext() {
        // Q runs A - P - Y - P, calling at P at 12:00 and ending there at 23:58; L runs P - Y - P - T, starting at P
        // at 00:04 and calling there again at 12:05, to reach T at 12:15; both run every day, and no one boards or
        // alights at P but at the end of Q. The vehicle of Q continues as L from where Q ends to where L starts, on the
        // next service day, not at midday, where both only call at P
        RaptorRouterBuilder builder = builder(RaptorConfig.builder().daysToScan(3).build(), "A", "P", "Y", "T");
        int[][] times = {{11 * 60 + 55, 12 * 60, 18 * 60, 23 * 60 + 58}, {4, 6 * 60, 12 * 60 + 5, 12 * 60 + 15}};
        List<List<String>> stops = List.of(List.of("A", "P", "Y", "P"), List.of("P", "Y", "P", "T"));
        List<String> routes = List.of("Q", "L");
        for (int r = 0; r < routes.size(); r++) {
            String route = routes.get(r);
            builder.addRoute(route, RaptorRouterTestBuilder.DEFAULT_ZONE_ID, stops.get(r));
            builder.addTrip(route + "-0", route);
            for (int i = 0; i < 4; i++) {
                // Q picks up at A and sets down at its end, L picks up and sets down at Y and sets down at T
                boolean pickUp = r == 0 ? i == 0 : i == 1;
                boolean setDown = r == 0 ? i == 3 : i == 1 || i == 3;
                builder.addStopTime(route, route + "-0", i, stops.get(r).get(i), times[r][i] * 60, times[r][i] * 60,
                        pickUp, setDown);
            }
        }
        builder.addTripTransfer(trips("P", "Q-0", "P", "L-0", TripTransfer.Type.IN_SEAT, 0));
        RaptorAlgorithm raptor = builder.build();
        QueryConfig config = QueryConfig.defaults();

        List<Connection> connections = route(raptor, Map.of("A", at(11, 50)), "T", config);
        assertEquals(1, connections.size());
        assertEquals(at(23, 58), connections.getFirst().getRouteLegs().getFirst().getArrivalTime());
        assertEquals(at(24, 4), connections.getFirst().getRouteLegs().getLast().getDepartureTime());
        assertEquals(at(24 + 12, 15), connections.getFirst().getArrivalTime());

        connections = raptor.connectionQuery(Map.of("T", at(24 + 12, 15)), Map.of("A", 0), TimeType.ARRIVAL, config);
        assertEquals(1, connections.size());
        assertEquals(at(11, 55), connections.getFirst().getDepartureTime());
        assertEquals(at(24, 4), connections.getFirst().getRouteLegs().getLast().getDepartureTime());
    }

    @Test
    void anInSeatTransfer_leavesTheOtherCallsToTheNextRule() {
        // Q runs A - P - Y - P, calling at P at 12:00 and ending there at 23:58; L runs P - Y - P - T, starting at P
        // at 00:04 and calling there again at 12:05, to reach T at 12:15; both run every day, and at midday riders
        // may alight from Q and board L at P. The vehicle of Q continues as L where Q ends, and the routes may not be
        // changed at P, or may: at midday the rule of the routes applies, not that of the vehicle
        for (boolean refused : new boolean[]{true, false}) {
            RaptorRouterBuilder builder = builder(RaptorConfig.builder().daysToScan(3).build(), "A", "P", "Y", "T");
            int[][] times = {{11 * 60 + 55, 12 * 60, 18 * 60, 23 * 60 + 58}, {4, 6 * 60, 12 * 60 + 5, 12 * 60 + 15}};
            List<List<String>> stops = List.of(List.of("A", "P", "Y", "P"), List.of("P", "Y", "P", "T"));
            List<String> routes = List.of("Q", "L");
            for (int r = 0; r < routes.size(); r++) {
                String route = routes.get(r);
                builder.addRoute(route, RaptorRouterTestBuilder.DEFAULT_ZONE_ID, stops.get(r));
                builder.addTrip(route + "-0", route);
                for (int i = 0; i < 4; i++) {
                    // Q picks up at A and sets down at P, L picks up at Y and at midday at P and sets down at Y and T
                    boolean pickUp = r == 0 ? i == 0 : i == 1 || i == 2;
                    boolean setDown = i == 1 || i == 3;
                    builder.addStopTime(route, route + "-0", i, stops.get(r).get(i), times[r][i] * 60, times[r][i] * 60,
                            pickUp, setDown);
                }
            }
            builder.addTripTransfer(trips("P", "Q-0", "P", "L-0", TripTransfer.Type.IN_SEAT, 0));
            if (refused) {
                builder.addTripTransfer(
                        new TripTransfer("P", "Q", null, "P", "L", null, TripTransfer.Type.NOT_POSSIBLE, 0));
            }
            RaptorAlgorithm raptor = builder.build();

            Connection connection = route(raptor, Map.of("A", at(11, 50)), "T", QueryConfig.defaults()).getFirst();
            assertEquals(refused ? at(24 + 12, 15) : at(12, 15), connection.getArrivalTime(), "refused " + refused);
            assertEquals(refused ? at(24, 4) : at(12, 5), connection.getRouteLegs().getLast().getDepartureTime(),
                    "refused " + refused);
        }
    }

    @Test
    void anInSeatTransfer_isNotHiddenByAChangeAtAnEarlierCallOfTheTrip() {
        // F calls at C at 08:08, in time for the X of 08:09, and ends there at 08:10, where alone its vehicle
        // continues: the change at the first call, from the same trip to an earlier X, does not cover staying on board
        QueryConfig config = QueryConfig.defaults();
        for (boolean changes : new boolean[]{false, true}) {
            RaptorAlgorithm raptor = linkedTripWhereARouteCallingTwiceEnds(8 * 60 + 8, changes);

            assertRidesTheLinkedTrip(route(raptor, Map.of("A", at(7, 55)), "E", config));
            assertRidesTheLinkedTrip(
                    raptor.connectionQuery(Map.of("E", at(8, 35)), Map.of("A", 0), TimeType.ARRIVAL, config));
            assertRidesTheLinkedTrip(
                    raptor.connectionRangeQuery(Map.of("A", at(7, 53)), Map.of("E", 0), TimeType.DEPARTURE,
                            Duration.ofMinutes(3), config));
        }
    }

    @Test
    void anInSeatTransfer_continuesFromTheLastOfTwoCallsAtTheSameTime_inEveryPassOfATimeWindow() {
        // F calls at C twice at 08:10, the second time where it ends: a query of several passes keeps the change of
        // either call, which the time of the call does not tell apart
        QueryConfig config = QueryConfig.defaults();
        for (boolean changes : new boolean[]{false, true}) {
            RaptorAlgorithm raptor = linkedTripWhereARouteCallingTwiceEnds(8 * 60 + 10, changes);

            assertRidesTheLinkedTrip(route(raptor, Map.of("A", at(7, 55)), "E", config));
            assertRidesTheLinkedTrip(
                    raptor.connectionRangeQuery(Map.of("A", at(7, 53)), Map.of("E", 0), TimeType.DEPARTURE,
                            Duration.ofMinutes(3), config));
            assertEquals(at(8, 35),
                    raptor.isolineRangeQuery(Map.of("A", at(7, 53)), TimeType.DEPARTURE, Duration.ofMinutes(3), config)
                            .get("E")
                            .getArrivalTime());
        }
    }

    @Test
    void anInSeatTransfer_continuesAsNoTripOfALaterDay() {
        // Q runs A - S at 09:50 every day, setting down no one at S; R runs S - T at 10:05, picking up no one at S, on
        // the day after the reference day only: the vehicle of Q continues as R on that day alone
        RaptorConfig raptorConfig = RaptorConfig.builder()
                .daysToScan(3)
                .maskProvider(new ServiceDaysMasker(Map.of("R", Set.of(1))))
                .build();
        RaptorRouterBuilder builder = builder(raptorConfig, "A", "S", "T");
        builder.addRoute("Q", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("A", "S"));
        builder.addRoute("R", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("S", "T"));
        addTripOfTwoStops(builder, "Q", "Q-0", List.of("A", "S"), 9 * 60 + 50, true, false);
        addTripOfTwoStops(builder, "R", "R-0", List.of("S", "T"), 10 * 60 + 5, false, true);
        builder.addTripTransfer(trips("S", "Q-0", "S", "R-0", TripTransfer.Type.IN_SEAT, 0));
        RaptorAlgorithm raptor = builder.build();
        QueryConfig config = QueryConfig.defaults();

        // the Q of the reference day does not continue as the R of the day after, a day and five minutes later
        assertEquals(at(24 + 10, 15), route(raptor, Map.of("A", at(9, 40)), "T", config).getFirst().getArrivalTime());
        assertEquals(at(24 + 9, 50), route(raptor, Map.of("A", at(9, 40)), "T", config).getFirst().getDepartureTime());
        assertEquals(at(24 + 9, 50),
                raptor.isolineQuery(Map.of("A", at(9, 40)), TimeType.DEPARTURE, config).get("T").getDepartureTime());

        // routing backward, the same
        List<Connection> connections = raptor.connectionQuery(Map.of("T", at(24 + 10, 20)), Map.of("A", 0),
                TimeType.ARRIVAL, config);
        assertEquals(List.of("Q-0", "R-0"), tripsOf(connections.getFirst()));
        assertEquals(at(24 + 9, 50), connections.getFirst().getDepartureTime());
    }

    @Test
    void anInSeatTransfer_continuesAsTheTripOfTheNextDayLeavingLessThan12HoursLater() {
        // Q runs A - S at 19:50 every day, reaching S at 20:00 and setting down no one there; R runs S - T, picking up
        // no one at S, on the day after the reference day only: the vehicle of Q continues as the R of the next day if
        // that leaves less than 12 hours after Q arrives, else it is another vehicle
        for (int seconds : new int[]{12 * 3600 - 1, 12 * 3600}) {
            RaptorConfig raptorConfig = RaptorConfig.builder()
                    .daysToScan(3)
                    .maskProvider(new ServiceDaysMasker(Map.of("R", Set.of(1))))
                    .build();
            RaptorRouterBuilder builder = builder(raptorConfig, "A", "S", "T");
            builder.addRoute("Q", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("A", "S"));
            builder.addRoute("R", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("S", "T"));
            addTripOfTwoStops(builder, "Q", "Q-0", List.of("A", "S"), 19 * 60 + 50, true, false);
            int departure = 20 * 3600 + seconds - 24 * 3600;
            builder.addTrip("R-0", "R");
            builder.addStopTime("R", "R-0", 0, "S", departure, departure, false, true);
            builder.addStopTime("R", "R-0", 1, "T", departure + 600, departure + 600, true, true);
            builder.addTripTransfer(trips("S", "Q-0", "S", "R-0", TripTransfer.Type.IN_SEAT, 0));
            RaptorAlgorithm raptor = builder.build();
            QueryConfig config = QueryConfig.defaults();

            List<Connection> connections = route(raptor, Map.of("A", at(19, 40)), "T", config);
            List<Connection> backward = raptor.connectionQuery(Map.of("T", at(24 + 9, 0)), Map.of("A", 0),
                    TimeType.ARRIVAL, config);
            if (seconds < 12 * 3600) {
                assertEquals(List.of("Q-0", "R-0"), tripsOf(connections.getFirst()));
                assertEquals(at(19, 50), connections.getFirst().getDepartureTime());
                assertEquals(at(19, 50), backward.getFirst().getDepartureTime());
            } else {
                assertTrue(connections.isEmpty());
                assertTrue(backward.isEmpty());
            }
        }
    }

    @Test
    void anInSeatTransfer_continuesAsNoTripOfTheNextDayLeavingAboutADayLater() {
        // Q runs A - S at 08:05 every day, reaching S at 08:17, as a realtime update has it late, and setting down no
        // one at S; R runs S - T at 08:12, picking up no one at S, on the day after the reference day only, as the R of
        // the reference day is canceled: the vehicle of Q does not continue as the R of the next day, which leaves 23
        // hours and 55 minutes after Q arrives, nor reaches the R of its own day
        RaptorConfig raptorConfig = RaptorConfig.builder()
                .daysToScan(3)
                .maskProvider(new ServiceDaysMasker(Map.of("R", Set.of(1))))
                .build();
        RaptorRouterBuilder builder = builder(raptorConfig, "A", "S", "T");
        builder.addRoute("Q", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("A", "S"));
        builder.addRoute("R", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("S", "T"));
        builder.addTrip("Q-0", "Q");
        builder.addStopTime("Q", "Q-0", 0, "A", 8 * 3600 + 5 * 60, 8 * 3600 + 5 * 60, true, false);
        builder.addStopTime("Q", "Q-0", 1, "S", 8 * 3600 + 17 * 60, 8 * 3600 + 17 * 60, false, false);
        addTripOfTwoStops(builder, "R", "R-0", List.of("S", "T"), 8 * 60 + 12, false, true);
        builder.addTripTransfer(trips("S", "Q-0", "S", "R-0", TripTransfer.Type.IN_SEAT, 0));
        RaptorAlgorithm raptor = builder.build();
        QueryConfig config = QueryConfig.defaults();

        assertTrue(route(raptor, Map.of("A", at(8, 0)), "T", config).isEmpty());
        assertTrue(raptor.connectionQuery(Map.of("T", at(24 + 8, 30)), Map.of("A", 0), TimeType.ARRIVAL, config)
                .isEmpty());
    }

    @Test
    void aLinkedTripOfAnotherServiceDay_isChangedToByTheNextRule() {
        // Q runs A - P at 09:50, reaching P at 10:00, on the reference day and the day before; R runs P - T at 10:02,
        // reaching T at 10:12, on the day before and the day after. The vehicle of Q continues as R, and the stop or a
        // rule of the routes takes five minutes to change: on the reference day, Q ends at P, and the R of the next day
        // is another vehicle, changed to as the next rule allows
        for (boolean byRoutes : new boolean[]{false, true}) {
            RaptorConfig raptorConfig = RaptorConfig.builder()
                    .daysToScan(3)
                    .maskProvider(new ServiceDaysMasker(Map.of("Q", Set.of(-1, 0), "R", Set.of(-1, 1))))
                    .build();
            RaptorRouterBuilder builder = builder(raptorConfig, "A", "P", "T");
            addRoute(builder, "Q", List.of("A", "P"), new int[]{0, 10}, 9 * 60 + 50);
            addRoute(builder, "R", List.of("P", "T"), new int[]{0, 10}, 10 * 60 + 2);
            builder.addTripTransfer(trips("P", "Q-0", "P", "R-0", TripTransfer.Type.IN_SEAT, 0));
            if (byRoutes) {
                builder.addTripTransfer(
                        new TripTransfer("P", "Q", null, "P", "R", null, TripTransfer.Type.MINIMUM_TIME, 300));
            } else {
                builder.addTransfer("P", "P", 300);
            }
            RaptorAlgorithm raptor = builder.build();
            QueryConfig config = QueryConfig.defaults();
            String variant = byRoutes ? "by the routes" : "by the stop";

            // the day before, the rider stays on board
            assertEquals(at(10 - 24, 12),
                    route(raptor, Map.of("A", at(9 - 24, 40)), "T", config).getFirst().getArrivalTime(), variant);

            List<Connection> forward = route(raptor, Map.of("A", at(9, 40)), "T", config);
            List<Connection> backward = raptor.connectionQuery(Map.of("T", at(24 + 10, 15)), Map.of("A", 0),
                    TimeType.ARRIVAL, config);
            for (List<Connection> connections : List.of(forward, backward)) {
                assertEquals(1, connections.size(), variant);
                assertEquals(List.of("Q-0", "R-0"), tripsOf(connections.getFirst()), variant);
                assertEquals(at(9, 50), connections.getFirst().getDepartureTime(), variant);
                assertEquals(at(24 + 10, 12), connections.getFirst().getArrivalTime(), variant);
            }
        }
    }

    @Test
    void aLinkedTripOfAnotherServiceDay_isWalkedToByTheNextRule() {
        // Q runs on the reference day alone and Y on the day after alone, and the rule of the routes Q and R takes five
        // minutes: the rider walks from Q to the R of the next day, another vehicle, as that rule tells, and stays on
        // board to Y, also where the R of the reference day runs and leads nowhere
        for (boolean everyDay : new boolean[]{true, false}) {
            Map<String, Set<Integer>> serviceDays = new HashMap<>(Map.of("Q", Set.of(0), "Y", Set.of(1)));
            if (!everyDay) {
                serviceDays.put("R", Set.of(1));
            }
            RaptorAlgorithm raptor = vehicleContinuingTwice(serviceDays, TripTransfer.Type.MINIMUM_TIME, 300);
            QueryConfig config = QueryConfig.defaults();
            String variant = "every day " + everyDay;

            List<Connection> connections = new ArrayList<>(route(raptor, Map.of("A", at(9, 40)), "E", config));
            connections.addAll(
                    raptor.connectionQuery(Map.of("E", at(24 + 10, 30)), Map.of("A", 0), TimeType.ARRIVAL, config));
            connections.add(raptor.isolineQuery(Map.of("A", at(9, 40)), TimeType.DEPARTURE, config).get("E"));
            assertEquals(3, connections.size(), variant);
            for (Connection connection : connections) {
                List<Leg> legs = connection.getLegs();
                assertEquals(List.of("A-P", "P-B", "B-D", "D-E"),
                        legs.stream().map(leg -> leg.getFromStopId() + "-" + leg.getToStopId()).toList(), variant);
                assertEquals(Leg.Type.WALK_TRANSFER, legs.get(1).getType(), variant);
                assertEquals(Duration.ofMinutes(5),
                        Duration.between(legs.get(1).getDepartureTime(), legs.get(1).getArrivalTime()), variant);
                assertEquals(at(24 + 10, 30), connection.getArrivalTime(), variant);
            }
        }
    }

    @Test
    void aVehicleContinuingOnALaterServiceDay_isReachedByTheTripOfThatDay() {
        // Q and R run every day and Y on the day after alone, and Q may change to R by staying on board alone: E is
        // reached by the vehicle of the day after, whose Q the search keeps besides the Q of the reference day it
        // boards first, though it reaches P a day later
        RaptorAlgorithm raptor = vehicleContinuingTwice(Map.of("Y", Set.of(1)), TripTransfer.Type.NOT_POSSIBLE, 0);
        QueryConfig config = QueryConfig.defaults();

        List<Connection> connections = new ArrayList<>(route(raptor, Map.of("A", at(9, 40)), "E", config));
        connections.add(raptor.isolineQuery(Map.of("A", at(9, 40)), TimeType.DEPARTURE, config).get("E"));
        assertEquals(2, connections.size());
        for (Connection connection : connections) {
            assertEquals(List.of("Q-0", "R-0", "Y-0"), tripsOf(connection));
            assertEquals(at(24 + 9, 50), connection.getDepartureTime());
            assertEquals(at(24 + 10, 30), connection.getArrivalTime());
        }
    }

    @Test
    void aVehicleContinuingOnALaterServiceDay_isReachedFromALaterTripChangingToIt() {
        // F runs O - S at 10:00 and 10:20, reaching S after 10, its first trip on the reference day alone; T runs S - U
        // at 10:15 every day, reaching U at 10:25, where it sets down no one; W runs U - V at 10:30 on the day after
        // alone, reaching V at 10:40 and picking up no one at U. The vehicle of F-0 continues as T, and that of T as W;
        // F-1 changes to T in no time, and F to T not otherwise: V is reached by the T of the day after, which F-1
        // changes to, though F-0 reaches S before it and changes to T sooner
        RaptorConfig raptorConfig = RaptorConfig.builder()
                .daysToScan(3)
                .maskProvider(new ServiceDaysMasker(Map.of("F-0", Set.of(0), "W", Set.of(1))))
                .build();
        RaptorRouterBuilder builder = builder(raptorConfig, "O", "S", "U", "V");
        addRoute(builder, "F", List.of("O", "S"), new int[]{0, 10}, 10 * 60, 10 * 60 + 20);
        builder.addRoute("T", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("S", "U"));
        builder.addRoute("W", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of("U", "V"));
        addTripOfTwoStops(builder, "T", "T-0", List.of("S", "U"), 10 * 60 + 15, true, false);
        addTripOfTwoStops(builder, "W", "W-0", List.of("U", "V"), 10 * 60 + 30, false, true);
        builder.addTripTransfer(new TripTransfer("S", "F", null, "S", "T", null, TripTransfer.Type.NOT_POSSIBLE, 0));
        builder.addTripTransfer(trips("S", "F-0", "S", "T-0", TripTransfer.Type.IN_SEAT, 0));
        builder.addTripTransfer(trips("S", "F-1", "S", "T-0", TripTransfer.Type.MINIMUM_TIME, 0));
        builder.addTripTransfer(trips("U", "T-0", "U", "W-0", TripTransfer.Type.IN_SEAT, 0));
        RaptorAlgorithm raptor = builder.build();
        QueryConfig config = QueryConfig.defaults();

        List<Connection> connections = new ArrayList<>(route(raptor, Map.of("O", at(9, 55)), "V", config));
        connections.add(raptor.isolineQuery(Map.of("O", at(9, 55)), TimeType.DEPARTURE, config).get("V"));
        assertEquals(2, connections.size());
        for (Connection connection : connections) {
            assertEquals(List.of("F-1", "T-0", "W-0"), tripsOf(connection));
            assertEquals(at(10, 20), connection.getDepartureTime());
            assertEquals(at(24 + 10, 40), connection.getArrivalTime());
        }
    }

    @Test
    void aTripTransferThatIsNotPossible_takesTheNextTrip() {
        // from trip a, the R of 08:05 is refused; the stop allows the R of 08:20
        RaptorRouterBuilder builder = builder("A", "S", "T");
        addRoute(builder, "Q", List.of("A", "S"), new int[]{0, 10}, 7 * 60 + 50);
        addRoute(builder, "R", List.of("S", "T"), new int[]{0, 10}, 8 * 60 + 5, 8 * 60 + 20);
        builder.addTripTransfer(trips("S", "Q-0", "S", "R-0", TripTransfer.Type.NOT_POSSIBLE, 0));
        RaptorAlgorithm raptor = builder.build();

        List<Connection> connections = route(raptor, Map.of("A", at(7, 50)), "T", QueryConfig.defaults());
        assertEquals(List.of("Q-0", "R-1"), tripsOf(connections.getFirst()));
    }

    @Test
    void theMostSpecificTripTransfer_applies() {
        // no trip of Q changes to R at S, but its trip of 07:50 changes to the R of 08:05 in no time
        RaptorRouterBuilder builder = builder("A", "S", "T");
        addRoute(builder, "Q", List.of("A", "S"), new int[]{0, 10}, 7 * 60 + 50, 8 * 60 + 50);
        addRoute(builder, "R", List.of("S", "T"), new int[]{0, 10}, 8 * 60 + 5, 9 * 60 + 5, 10 * 60 + 5);
        builder.addTripTransfer(new TripTransfer("S", "Q", null, "S", "R", null, TripTransfer.Type.NOT_POSSIBLE, 0));
        builder.addTripTransfer(trips("S", "Q-0", "S", "R-0", TripTransfer.Type.MINIMUM_TIME, 0));
        RaptorAlgorithm raptor = builder.build();

        assertEquals(List.of("Q-0", "R-0"),
                tripsOf(route(raptor, Map.of("A", at(7, 50)), "T", QueryConfig.defaults()).getFirst()));
        assertTrue(route(raptor, Map.of("A", at(8, 0)), "T", QueryConfig.defaults()).isEmpty());
    }

    @Test
    void aTripTransferNamingARouteOrTripTheRouterDoesNotHave_isRejected() {
        // an unknown trip, a trip of another route than the one named, and an unknown route
        List<TripTransfer> invalid = List.of(trips("S", "Q-0", "S", "unknown", TripTransfer.Type.NOT_POSSIBLE, 0),
                new TripTransfer("S", "R", "Q-0", "S", null, null, TripTransfer.Type.NOT_POSSIBLE, 0),
                new TripTransfer("S", "unknown", null, "S", "R", null, TripTransfer.Type.NOT_POSSIBLE, 0));
        for (TripTransfer tripTransfer : invalid) {
            RaptorRouterBuilder builder = builder("A", "S", "T");
            addRoute(builder, "Q", List.of("A", "S"), new int[]{0, 10}, 7 * 60 + 50);
            addRoute(builder, "R", List.of("S", "T"), new int[]{0, 10}, 8 * 60 + 5);
            builder.addTripTransfer(tripTransfer);

            assertThrows(IllegalArgumentException.class, builder::build, tripTransfer::toString);
        }
    }

    @Test
    void aTripTransferNamingNoRouteOrTrip_isRejected() {
        RaptorRouterBuilder builder = builder("A", "S");
        assertThrows(IllegalArgumentException.class, () -> builder.addTripTransfer(
                new TripTransfer("A", null, null, "S", null, null, TripTransfer.Type.NOT_POSSIBLE, 0)));
    }

    /**
     * Runs the trips of the routes and the trips given on their days only, counted from the reference day, and every
     * other trip on every day.
     */
    private static final class ServiceDaysMasker implements RaptorTripMaskProvider {

        private final Map<String, Set<Integer>> serviceDays;
        private Map<String, String[]> tripIds = Map.of();

        ServiceDaysMasker(Map<String, Set<Integer>> serviceDays) {
            this.serviceDays = serviceDays;
        }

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
            int day = (int) ChronoUnit.DAYS.between(RaptorRouterTestBuilder.DEFAULT_REFERENCE_DATE, date);
            Map<String, RouteTripMask> tripMasks = new HashMap<>();
            tripIds.forEach((route, trips) -> {
                Set<Integer> routeDays = serviceDays.getOrDefault(route, Set.of(day));
                boolean[] tripMask = new boolean[trips.length];
                for (int i = 0; i < trips.length; i++) {
                    tripMask[i] = serviceDays.getOrDefault(trips[i], routeDays).contains(day);
                }
                tripMasks.put(route, new RouteTripMask(tripMask));
            });
            return new DayTripMask(getServiceIdForDate(date), date, tripMasks);
        }
    }

    /**
     * Counts the rounds of the searches while it is open, by the message the route scanner logs for each.
     */
    private static final class RoundCounter implements AutoCloseable {

        private final Logger logger = (Logger) LoggerFactory.getLogger(RouteScanner.class);
        private final ListAppender<ILoggingEvent> events = new ListAppender<>();
        private final @Nullable Level level = logger.getLevel();

        RoundCounter() {
            logger.setLevel(Level.DEBUG);
            events.start();
            logger.addAppender(events);
        }

        /**
         * The rounds counted since the last call.
         */
        int take() {
            int rounds = (int) events.list.stream()
                    .filter(event -> event.getFormattedMessage().startsWith("Scanning routes for round"))
                    .count();
            events.list.clear();
            return rounds;
        }

        @Override
        public void close() {
            logger.detachAppender(events);
            logger.setLevel(level);
        }
    }

}
