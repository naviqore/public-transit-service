package org.naviqore.raptor.router;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.naviqore.raptor.*;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A realtime layer over a router: its realtime trips run in place of their scheduled trips on their service days, the
 * trips it switches off do not run, and the router itself stays as scheduled.
 * <p>
 * Route R calls at A, B and C, its trips t1 at 10:00, 10:10 and 10:20, t2 half an hour later, and night at 23:50, 24:00
 * and 24:10. Route S calls at C and D, its trips s1 at 10:30 and 10:40, s2 at 11:00 and 11:10.
 * <p>
 * The trip transfers of a router apply to the realtime trips of their trips and routes, as to the trips of a router
 * built with them: a router with trip transfers at C has the trips t1 and t2 of route R, and on route S the trips s1 at
 * 10:25 and 10:35, s2 half an hour later and s3 an hour later. With trip u of route R, which t1 overtakes, the router
 * splits route R in two.
 */
class RealtimeLayerTest {

    private static final ZoneId ZONE_ID = RaptorRouterTestBuilder.DEFAULT_ZONE_ID;
    private static final LocalDate DAY = RaptorRouterTestBuilder.DEFAULT_REFERENCE_DATE;
    private static final List<String> ROUTE_R = List.of("A", "B", "C");
    private static final List<String> ROUTE_S = List.of("C", "D");
    // the numbers of the travel modes of the realtime trips
    private static final int BUS = 0;
    private static final int RAIL = 1;

    private final RaptorRouter router = build();

    private static RaptorRouter build() {
        RaptorRouterBuilder builder = RaptorRouter.builder(RaptorConfig.defaults());
        Stream.of("A", "B", "C", "D").forEach(builder::addStop);
        builder.addRoute("R", ZONE_ID, ROUTE_R);
        addTrip(builder, "R", "t1", ROUTE_R, 600, 610, 620);
        addTrip(builder, "R", "t2", ROUTE_R, 630, 640, 650);
        addTrip(builder, "R", "night", ROUTE_R, 1430, 1440, 1450);
        builder.addRoute("S", ZONE_ID, ROUTE_S);
        addTrip(builder, "S", "s1", ROUTE_S, 630, 640);
        addTrip(builder, "S", "s2", ROUTE_S, 660, 670);
        return builder.build();
    }

    private static RaptorRouter buildWith(boolean refuseTransfersAtC, TripTransfer... tripTransfers) {
        RaptorRouterBuilder builder = RaptorRouter.builder(RaptorConfig.defaults());
        Stream.of("A", "B", "C", "D").forEach(builder::addStop);
        builder.addRoute("R", ZONE_ID, ROUTE_R);
        addTrip(builder, "R", "t1", ROUTE_R, 600, 610, 620);
        addTrip(builder, "R", "t2", ROUTE_R, 630, 640, 650);
        builder.addRoute("S", ZONE_ID, ROUTE_S);
        addTrip(builder, "S", "s1", ROUTE_S, 625, 635);
        addTrip(builder, "S", "s2", ROUTE_S, 655, 665);
        addTrip(builder, "S", "s3", ROUTE_S, 685, 695);
        if (refuseTransfersAtC) {
            builder.refuseTransfers("C", "C");
        }
        Arrays.stream(tripTransfers).forEach(builder::addTripTransfer);
        return builder.build();
    }

    private static TripTransfer tripTransfer(String fromTripId, String toTripId, TripTransfer.Type type, int duration) {
        return new TripTransfer("C", null, fromTripId, "C", null, toTripId, type, duration);
    }

    // the router with trip transfers and trip u, and the realtime trips of their realtime routes as a router built with
    // them has them, each realtime trip at minutes from the start of its service day
    private static RaptorRouter buildSplit(RaptorConfig config, List<TripTransfer> tripTransfers,
                                           Map<String, int[]> realtimeTrips) {
        RaptorRouterBuilder builder = RaptorRouter.builder(config);
        Stream.of("A", "B", "C", "D").forEach(builder::addStop);
        builder.addRoute("R", ZONE_ID, ROUTE_R);
        addTrip(builder, "R", "u", ROUTE_R, 595, 615, 628);
        addTrip(builder, "R", "t1", ROUTE_R, 600, 610, 620);
        addTrip(builder, "R", "t2", ROUTE_R, 630, 640, 650);
        builder.addRoute("S", ZONE_ID, ROUTE_S);
        addTrip(builder, "S", "s1", ROUTE_S, 625, 635);
        addTrip(builder, "S", "s2", ROUTE_S, 655, 665);
        addTrip(builder, "S", "s3", ROUTE_S, 685, 695);
        for (String routeId : List.of("R", "S")) {
            List<String> stops = routeId.equals("R") ? ROUTE_R : ROUTE_S;
            List<String> trips = realtimeTrips.keySet().stream().filter(id -> routeOf(id).equals(routeId)).toList();
            if (!trips.isEmpty()) {
                builder.addRoute(routeId + "@realtime", ZONE_ID, stops);
                trips.forEach(id -> addTrip(builder, routeId + "@realtime", id, stops, realtimeTrips.get(id)));
            }
        }
        tripTransfers.forEach(builder::addTripTransfer);
        return builder.build();
    }

    private static String routeOf(String tripId) {
        return tripId.startsWith("s") ? "S" : "R";
    }

    private static String realtimeTripId(String tripId, LocalDate serviceDay) {
        return tripId + "@realtime:" + serviceDay;
    }

    private static LocalDate serviceDayOf(String realtimeTripId) {
        return LocalDate.parse(realtimeTripId.substring(realtimeTripId.indexOf(':') + 1));
    }

    private static String scheduledTripOf(String realtimeTripId) {
        return realtimeTripId.substring(0, realtimeTripId.indexOf('@'));
    }

    // the trip transfers of a router built with realtime trips: those naming routes also name their realtime routes,
    // and those naming trips name them and their realtime trips on any service days
    private static List<TripTransfer> withRealtimeTrips(List<TripTransfer> tripTransfers, Set<String> realtimeTrips) {
        List<TripTransfer> result = new ArrayList<>();
        for (TripTransfer transfer : tripTransfers) {
            for (String fromRouteId : withRealtimeRoute(transfer.fromRouteId())) {
                for (String toRouteId : withRealtimeRoute(transfer.toRouteId())) {
                    for (String fromTripId : withRealtimeTrips(transfer.fromTripId(), realtimeTrips)) {
                        for (String toTripId : withRealtimeTrips(transfer.toTripId(), realtimeTrips)) {
                            result.add(new TripTransfer("C", fromRouteId, fromTripId, "C", toRouteId, toTripId,
                                    transfer.type(), transfer.duration()));
                        }
                    }
                }
            }
        }
        return result;
    }

    private static List<@Nullable String> withRealtimeTrips(@Nullable String tripId, Set<String> realtimeTrips) {
        List<@Nullable String> tripIds = new ArrayList<>();
        tripIds.add(tripId);
        if (tripId != null) {
            realtimeTrips.stream().filter(id -> scheduledTripOf(id).equals(tripId)).sorted().forEach(tripIds::add);
        }
        return tripIds;
    }

    private static List<@Nullable String> withRealtimeRoute(@Nullable String routeId) {
        return routeId == null ? Collections.singletonList(null) : List.of(routeId, routeId + "@realtime");
    }

    // the trips of the fastest connection from A to C with a layer, where the realtime trip of trip r of route R runs
    // as fast as the trip of another route, which a router built with the realtime trip takes as well
    private static List<String> tripsOfEquallyFastTrips(String otherRouteId) {
        List<String> stops = List.of("A", "C");
        RaptorRouterBuilder builder = RaptorRouter.builder(RaptorConfig.defaults());
        RaptorRouterBuilder rebuiltBuilder = RaptorRouter.builder(RaptorConfig.defaults());
        for (RaptorRouterBuilder routerBuilder : List.of(builder, rebuiltBuilder)) {
            Stream.of("A", "C").forEach(routerBuilder::addStop);
            routerBuilder.addRoute("R", ZONE_ID, stops);
            addTrip(routerBuilder, "R", "r", stops, 610, 630);
            routerBuilder.addRoute(otherRouteId, ZONE_ID, stops);
            addTrip(routerBuilder, otherRouteId, "other", stops, 600, 620);
        }
        rebuiltBuilder.addRoute("R@realtime", ZONE_ID, stops);
        addTrip(rebuiltBuilder, "R@realtime", "r@realtime", stops, 600, 620);
        RaptorRouter router = builder.build();
        RealtimeLayer.Builder layer = router.realtimeLayerBuilder();
        addRealtimeTrip(layer, "R", "r", DAY, stops, 600, 620);

        List<String> trips = trips(fastest(router.withRealtime(layer.build()), "A", "C", at(9, 55)));
        assertThat(trips).isEqualTo(trips(fastest(rebuiltBuilder.build(), "A", "C", at(9, 55))));
        return trips;
    }

    private static String describe(Connection connection) {
        return connection.getLegs().stream().map(RealtimeLayerTest::describeLeg).collect(Collectors.joining(", "));
    }

    private static String describeLeg(Leg leg) {
        return "%s %s %s %s-%s %s-%s".formatted(leg.getType(), leg.getRouteId(), leg.getTripId(), leg.getFromStopId(),
                leg.getToStopId(), leg.getDepartureTime(), leg.getArrivalTime());
    }

    // the answers to departure and arrival queries for connections and isolines, of single times and time windows
    private static List<String> answers(RaptorAlgorithm raptor) {
        List<String> answers = new ArrayList<>();
        QueryConfig config = QueryConfig.defaults();
        for (int day = -1; day <= 1; day++) {
            for (int minute = 9 * 60 + 40; minute <= 11 * 60 + 30; minute += 5) {
                OffsetDateTime time = at(minute / 60, minute % 60).plusDays(day);
                for (TimeType timeType : TimeType.values()) {
                    for (List<String> stops : List.of(List.of("A", "D"), List.of("B", "D"), List.of("A", "C"))) {
                        Map<String, OffsetDateTime> sources = Map.of(
                                timeType == TimeType.DEPARTURE ? stops.getFirst() : stops.getLast(), time);
                        Map<String, Integer> targets = Map.of(
                                timeType == TimeType.DEPARTURE ? stops.getLast() : stops.getFirst(), 0);
                        raptor.connectionQuery(sources, targets, timeType, config)
                                .forEach(connection -> answers.add(describe(connection)));
                        raptor.connectionRangeQuery(sources, targets, timeType, Duration.ofMinutes(30), config)
                                .forEach(connection -> answers.add("range " + describe(connection)));
                    }
                    Map<String, OffsetDateTime> source = Map.of(timeType == TimeType.DEPARTURE ? "A" : "D", time);
                    new TreeMap<>(raptor.isolineQuery(source, timeType, config)).forEach(
                            (stop, connection) -> answers.add("isoline " + stop + ": " + describe(connection)));
                    new TreeMap<>(raptor.isolineRangeQuery(source, timeType, Duration.ofMinutes(30), config)).forEach(
                            (stop, connection) -> answers.add("range isoline " + stop + ": " + describe(connection)));
                }
            }
        }
        return answers;
    }

    private static void addTrip(RaptorRouterBuilder builder, String routeId, String tripId, List<String> stops,
                                int... minutes) {
        builder.addTrip(tripId, routeId);
        for (int i = 0; i < stops.size(); i++) {
            builder.addStopTime(routeId, tripId, i, stops.get(i), minutes[i] * 60, minutes[i] * 60);
        }
    }

    // the realtime trip of a trip on a service day, at the given minutes from the start of the day at its stops
    private static void addRealtimeTrip(RealtimeLayer.Builder layer, String routeId, String tripId,
                                        LocalDate serviceDay, List<String> stops, int... minutes) {
        String id = tripId + "@realtime";
        layer.addTrip(id, routeId, tripId, serviceDay, BUS, false, false);
        for (int i = 0; i < stops.size(); i++) {
            layer.addStopTime(id, stops.get(i), minutes[i] * 60, minutes[i] * 60, true, true);
        }
    }

    private static OffsetDateTime at(int hour, int minute) {
        return DAY.atTime(hour, minute).atZone(ZONE_ID).toOffsetDateTime();
    }

    private static List<Connection> connections(RaptorAlgorithm raptor, String from, String to, OffsetDateTime time,
                                                TimeType timeType, QueryConfig config) {
        Map<String, OffsetDateTime> sources = Map.of(timeType == TimeType.DEPARTURE ? from : to, time);
        Map<String, Integer> targets = Map.of(timeType == TimeType.DEPARTURE ? to : from, 0);
        return raptor.connectionQuery(sources, targets, timeType, config);
    }

    private static Connection fastest(RaptorAlgorithm raptor, String from, String to, OffsetDateTime time) {
        List<Connection> connections = connections(raptor, from, to, time, TimeType.DEPARTURE, QueryConfig.defaults());
        assertThat(connections).isNotEmpty();
        return connections.getFirst();
    }

    private static List<String> trips(Connection connection) {
        return connection.getRouteLegs().stream().map(Leg::getTripId).toList();
    }

    // the router runs t1 and t2 on the reference day, whose services are 'weekday', and on the day after, whose
    // services have the id of the reference date and 'weekday'; the layer switches t1 off on the reference day
    private static RaptorAlgorithm switchedOffOnADayWhoseDatePrefixesTheServicesOfTheNext() {
        RaptorConfig config = RaptorConfig.builder()
                .daysToScan(1)
                .maskProvider(new ServicesByDate(Map.of(DAY, "weekday", DAY.plusDays(1), DAY + "|weekday")))
                .build();
        RaptorRouterBuilder builder = RaptorRouter.builder(config);
        Stream.of("A", "B", "C").forEach(builder::addStop);
        builder.addRoute("R", ZONE_ID, ROUTE_R);
        addTrip(builder, "R", "t1", ROUTE_R, 600, 610, 620);
        addTrip(builder, "R", "t2", ROUTE_R, 630, 640, 650);
        RaptorRouter router = builder.build();
        return router.withRealtime(router.realtimeLayerBuilder().switchOff("R", "t1", DAY).build());
    }

    private RaptorAlgorithm delayed(String tripId, int minutes) {
        RealtimeLayer.Builder layer = router.realtimeLayerBuilder();
        int[] scheduled = tripId.equals("t1") ? new int[]{600, 610, 620} : new int[]{630, 640, 650};
        addRealtimeTrip(layer, "R", tripId, DAY, ROUTE_R, scheduled[0] + minutes, scheduled[1] + minutes,
                scheduled[2] + minutes);
        return router.withRealtime(layer.build());
    }

    @Test
    void delayedTrip_isRiddenAtItsExpectedTimes() {
        Connection connection = fastest(delayed("t1", 5), "A", "C", at(10, 0));

        assertThat(trips(connection)).containsExactly("t1@realtime");
        assertThat(connection.getRouteLegs().getFirst().getRouteId()).isEqualTo("R@realtime");
        assertThat(connection.getDepartureTime()).isEqualTo(at(10, 5));
        assertThat(connection.getArrivalTime()).isEqualTo(at(10, 25));
    }

    @Test
    void router_staysAsScheduled() {
        delayed("t1", 5);

        Connection connection = fastest(router, "A", "C", at(10, 0));

        assertThat(trips(connection)).containsExactly("t1");
        assertThat(connection.getArrivalTime()).isEqualTo(at(10, 20));
    }

    @Test
    void queryAsScheduled_ridesTheScheduledTrip() {
        List<Connection> connections = connections(delayed("t1", 5), "A", "C", at(10, 0), TimeType.DEPARTURE,
                QueryConfig.builder().realtime(false).build());

        assertThat(connections).hasSize(1);
        assertThat(trips(connections.getFirst())).containsExactly("t1");
    }

    @Test
    void switchedOffTrip_doesNotRun() {
        RealtimeLayer layer = router.realtimeLayerBuilder().switchOff("R", "t1", DAY).build();

        Connection connection = fastest(router.withRealtime(layer), "A", "C", at(10, 0));

        assertThat(trips(connection)).containsExactly("t2");
    }

    @Test
    void tripsSwitchedOffOnDaysWithTheSameServices_runOnTheOtherDay() {
        // the router's mask provider gives every day the same services, so only the date tells the days apart
        RealtimeLayer layer = router.realtimeLayerBuilder()
                .switchOff("R", "t1", DAY.minusDays(1))
                .switchOff("R", "t2", DAY)
                .build();
        RaptorAlgorithm raptor = router.withRealtime(layer);

        assertThat(trips(fastest(raptor, "A", "C", at(10, 0).minusDays(1)))).containsExactly("t2");
        assertThat(trips(fastest(raptor, "A", "C", at(10, 0)))).containsExactly("t1");
    }

    @Test
    void dayTheLayerChanges_isCachedApartFromADayOfServicesNamedAfterItsDate() {
        RaptorAlgorithm raptor = switchedOffOnADayWhoseDatePrefixesTheServicesOfTheNext();

        assertThat(trips(fastest(raptor, "A", "C", at(10, 0)))).containsExactly("t2");
        assertThat(trips(fastest(raptor, "A", "C", at(10, 0).plusDays(1)))).containsExactly("t1");
    }

    @Test
    void dayOfServicesNamedAfterTheDateOfADayTheLayerChanges_isCachedApartFromIt() {
        RaptorAlgorithm raptor = switchedOffOnADayWhoseDatePrefixesTheServicesOfTheNext();

        assertThat(trips(fastest(raptor, "A", "C", at(10, 0).plusDays(1)))).containsExactly("t1");
        assertThat(trips(fastest(raptor, "A", "C", at(10, 0)))).containsExactly("t2");
    }

    @Test
    void skippedStop_isNeitherBoardedNorLeft() {
        RealtimeLayer.Builder layer = router.realtimeLayerBuilder();
        layer.addTrip("t1@realtime", "R", "t1", DAY, BUS, false, false);
        layer.addStopTime("t1@realtime", "A", 600 * 60, 600 * 60, true, true);
        layer.addStopTime("t1@realtime", "B", 610 * 60, 610 * 60, false, false);
        layer.addStopTime("t1@realtime", "C", 620 * 60, 620 * 60, true, true);
        RaptorAlgorithm raptor = router.withRealtime(layer.build());

        assertThat(trips(fastest(raptor, "A", "B", at(10, 0)))).containsExactly("t2");
        assertThat(trips(fastest(raptor, "B", "C", at(10, 0)))).containsExactly("t2");
        assertThat(trips(fastest(raptor, "A", "C", at(10, 0)))).containsExactly("t1@realtime");
    }

    @Test
    void delayedTrip_isOvertakenByTheNextTrip_andRiddenAfterIt() {
        RaptorAlgorithm raptor = delayed("t1", 40);

        Connection overtaking = fastest(raptor, "A", "C", at(10, 0));
        Connection overtaken = fastest(raptor, "A", "C", at(10, 31));

        assertThat(trips(overtaking)).containsExactly("t2");
        assertThat(trips(overtaken)).containsExactly("t1@realtime");
        assertThat(overtaken.getArrivalTime()).isEqualTo(at(11, 0));
    }

    @Test
    void delayedTrip_catchesAConnectingTrip_orMissesIt() {
        Connection caught = fastest(delayed("t1", 5), "A", "D", at(10, 0));
        Connection missed = fastest(delayed("t1", 12), "A", "D", at(10, 0));

        assertThat(trips(caught)).containsExactly("t1@realtime", "s1");
        assertThat(caught.getArrivalTime()).isEqualTo(at(10, 40));
        // reaching C earliest, on the delayed trip
        assertThat(trips(missed)).containsExactly("t1@realtime", "s2");
        assertThat(missed.getArrivalTime()).isEqualTo(at(11, 10));
    }

    @Test
    void connectingTrip_delayed_isCaught() {
        RealtimeLayer.Builder layer = router.realtimeLayerBuilder();
        addRealtimeTrip(layer, "S", "s1", DAY, ROUTE_S, 655, 665);

        Connection connection = fastest(router.withRealtime(layer.build()), "A", "D", at(10, 0));

        assertThat(trips(connection)).containsExactly("t1", "s1@realtime");
        assertThat(connection.getArrivalTime()).isEqualTo(at(11, 5));
    }

    @Test
    void arrivalQuery_leavesAsLateAsTheDelayedTripAllows() {
        List<Connection> connections = connections(delayed("t1", 5), "A", "C", at(10, 30), TimeType.ARRIVAL,
                QueryConfig.defaults());

        assertThat(connections).hasSize(1);
        assertThat(trips(connections.getFirst())).containsExactly("t1@realtime");
        assertThat(connections.getFirst().getDepartureTime()).isEqualTo(at(10, 5));
        assertThat(connections.getFirst().getArrivalTime()).isEqualTo(at(10, 25));
    }

    @Test
    void rangeQuery_findsTheDelayedTripInTheWindow() {
        List<Connection> connections = delayed("t1", 5).connectionRangeQuery(Map.of("A", at(10, 0)), Map.of("C", 0),
                TimeType.DEPARTURE, Duration.ofHours(1), QueryConfig.defaults());

        assertThat(connections).extracting(RealtimeLayerTest::trips)
                .containsExactly(List.of("t1@realtime"), List.of("t2"));
        assertThat(connections.getFirst().getDepartureTime()).isEqualTo(at(10, 5));
    }

    @Test
    void isoline_reachesTheStopsOnTheDelayedTrip() {
        Map<String, Connection> isolines = delayed("t1", 5).isolineQuery(Map.of("A", at(10, 0)), TimeType.DEPARTURE,
                QueryConfig.defaults());

        assertThat(trips(isolines.get("C"))).containsExactly("t1@realtime");
        assertThat(isolines.get("C").getArrivalTime()).isEqualTo(at(10, 25));
        assertThat(isolines.get("D").getArrivalTime()).isEqualTo(at(10, 40));
    }

    @Test
    void filteredRealtimeTrip_isNotRidden() {
        QueryConfig wheelchair = QueryConfig.builder().wheelchairAccessible(true).build();
        QueryConfig rail = QueryConfig.builder().travelModes(1L << RAIL).build();

        // the router's trips run whatever the filters, as its mask provider has no information on them
        assertThat(connections(delayed("t1", 5), "A", "C", at(10, 0), TimeType.DEPARTURE, wheelchair)).extracting(
                RealtimeLayerTest::trips).containsExactly(List.of("t2"));
        assertThat(connections(delayed("t1", 5), "A", "C", at(10, 0), TimeType.DEPARTURE, rail)).extracting(
                RealtimeLayerTest::trips).containsExactly(List.of("t2"));
    }

    @Test
    void realtimeTripOfATravelModeOfTheFilter_isRidden() {
        QueryConfig busAndRail = QueryConfig.builder().travelModes((1L << BUS) | (1L << RAIL)).build();

        assertThat(connections(delayed("t1", 5), "A", "C", at(10, 0), TimeType.DEPARTURE, busAndRail)).extracting(
                RealtimeLayerTest::trips).containsExactly(List.of("t1@realtime"));
    }

    @Test
    void realtimeTripOfTheDayBefore_isRiddenAfterMidnight() {
        RealtimeLayer.Builder layer = router.realtimeLayerBuilder();
        addRealtimeTrip(layer, "R", "night", DAY.minusDays(1), ROUTE_R, 1460, 1470, 1480);

        Connection connection = fastest(router.withRealtime(layer.build()), "A", "C", at(0, 0));

        assertThat(trips(connection)).containsExactly("night@realtime");
        assertThat(connection.getDepartureTime()).isEqualTo(at(0, 20));
        assertThat(connection.getArrivalTime()).isEqualTo(at(0, 40));
    }

    @Test
    void tripTransferFromADelayedTrip_appliesToItsRealtimeTrip() {
        RaptorRouter router = buildWith(false, tripTransfer("t1", "s1", TripTransfer.Type.NOT_POSSIBLE, 0));
        RealtimeLayer.Builder layer = router.realtimeLayerBuilder();
        addRealtimeTrip(layer, "R", "t1", DAY, ROUTE_R, 602, 612, 622);

        Connection connection = fastest(router.withRealtime(layer.build()), "A", "D", at(10, 0));

        assertThat(trips(connection)).doesNotContain("s1");
        assertThat(connection.getArrivalTime()).isEqualTo(at(11, 5));
    }

    @Test
    void tripTransferToADelayedTrip_appliesToItsRealtimeTrip() {
        RaptorRouter router = buildWith(false, tripTransfer("t1", "s1", TripTransfer.Type.NOT_POSSIBLE, 0));
        RealtimeLayer.Builder layer = router.realtimeLayerBuilder();
        addRealtimeTrip(layer, "S", "s1", DAY, ROUTE_S, 626, 636);

        Connection connection = fastest(router.withRealtime(layer.build()), "A", "D", at(10, 0));

        assertThat(trips(connection)).doesNotContain("s1@realtime");
        assertThat(connection.getArrivalTime()).isEqualTo(at(11, 5));
    }

    @Test
    void tripTransferOfATripDelayedOnAnotherDay_appliesToTheTripOnItsDay() {
        RaptorRouter router = buildWith(false, tripTransfer("t1", "s1", TripTransfer.Type.NOT_POSSIBLE, 0));
        RealtimeLayer.Builder layer = router.realtimeLayerBuilder();
        addRealtimeTrip(layer, "R", "t1", DAY.minusDays(1), ROUTE_R, 602, 612, 622);
        RaptorAlgorithm raptor = router.withRealtime(layer.build());

        assertThat(fastest(raptor, "A", "D", at(10, 0)).getArrivalTime()).isEqualTo(at(11, 5));
        assertThat(fastest(raptor, "A", "D", at(10, 0).minusDays(1)).getArrivalTime()).isEqualTo(
                at(11, 5).minusDays(1));
    }

    @Test
    void inSeatTransferFromADelayedTrip_staysInTheVehicle() {
        RaptorRouter router = buildWith(false, tripTransfer("t1", "s1", TripTransfer.Type.IN_SEAT, 0));
        RealtimeLayer.Builder layer = router.realtimeLayerBuilder();
        addRealtimeTrip(layer, "R", "t1", DAY, ROUTE_R, 605, 615, 625);

        Connection connection = fastest(router.withRealtime(layer.build()), "A", "D", at(10, 0));

        assertThat(trips(connection)).containsExactly("t1@realtime", "s1");
        assertThat(connection.getArrivalTime()).isEqualTo(at(10, 35));
    }

    @Test
    void inSeatTransferBetweenDelayedTrips_staysInTheVehicle() {
        RaptorRouter router = buildWith(false, tripTransfer("t1", "s1", TripTransfer.Type.IN_SEAT, 0));
        RealtimeLayer.Builder layer = router.realtimeLayerBuilder();
        addRealtimeTrip(layer, "R", "t1", DAY, ROUTE_R, 610, 620, 630);
        addRealtimeTrip(layer, "S", "s1", DAY, ROUTE_S, 630, 640);

        Connection connection = fastest(router.withRealtime(layer.build()), "A", "D", at(10, 0));

        assertThat(trips(connection)).containsExactly("t1@realtime", "s1@realtime");
        assertThat(connection.getArrivalTime()).isEqualTo(at(10, 40));
    }

    @Test
    void routeTransfer_appliesToTheRealtimeTripsOfTheRoute() {
        RaptorRouter router = buildWith(false,
                new TripTransfer("C", "R", null, "C", "S", null, TripTransfer.Type.MINIMUM_TIME, 600));
        RealtimeLayer.Builder tooEarly = router.realtimeLayerBuilder();
        addRealtimeTrip(tooEarly, "S", "s1", DAY, ROUTE_S, 628, 638);
        RealtimeLayer.Builder inTime = router.realtimeLayerBuilder();
        addRealtimeTrip(inTime, "S", "s1", DAY, ROUTE_S, 631, 641);

        Connection missed = fastest(router.withRealtime(tooEarly.build()), "A", "D", at(10, 0));
        Connection caught = fastest(router.withRealtime(inTime.build()), "A", "D", at(10, 0));

        assertThat(missed.getArrivalTime()).isEqualTo(at(11, 5));
        assertThat(trips(caught)).containsExactly("t1", "s1@realtime");
        assertThat(caught.getArrivalTime()).isEqualTo(at(10, 41));
    }

    @Test
    void tripTransferAtAStopRefusingTransfers_letsTheRealtimeTripChange() {
        RaptorRouter router = buildWith(true, tripTransfer("t1", "s1", TripTransfer.Type.MINIMUM_TIME, 120));
        RealtimeLayer.Builder layer = router.realtimeLayerBuilder();
        addRealtimeTrip(layer, "R", "t1", DAY, ROUTE_R, 602, 612, 622);

        Connection connection = fastest(router.withRealtime(layer.build()), "A", "D", at(10, 0));

        assertThat(trips(connection)).containsExactly("t1@realtime", "s1");
        assertThat(connection.getArrivalTime()).isEqualTo(at(10, 35));
    }

    @Test
    void tripTransfersOfOvertakingRealtimeTrips_applyToEach() {
        RaptorRouter router = buildWith(false, tripTransfer("t2", "s2", TripTransfer.Type.NOT_POSSIBLE, 0));
        RealtimeLayer.Builder layer = router.realtimeLayerBuilder();
        // t2 overtakes the delayed t1 between B and C
        addRealtimeTrip(layer, "R", "t1", DAY, ROUTE_R, 600, 625, 650);
        addRealtimeTrip(layer, "R", "t2", DAY, ROUTE_R, 631, 640, 645);
        RaptorAlgorithm raptor = router.withRealtime(layer.build());

        Connection overtaken = fastest(raptor, "A", "D", at(10, 0));
        Connection overtaking = fastest(raptor, "A", "D", at(10, 30));

        assertThat(trips(overtaken)).containsExactly("t1@realtime", "s2");
        assertThat(overtaken.getArrivalTime()).isEqualTo(at(11, 5));
        assertThat(trips(overtaking)).containsExactly("t2@realtime", "s3");
        assertThat(overtaking.getArrivalTime()).isEqualTo(at(11, 35));
    }

    @Test
    void layerOverARouteTheRouterSplits_routesAsARouterBuiltWithTheRealtimeTrips() {
        List<TripTransfer> tripTransfers = List.of(
                new TripTransfer("C", "R", null, "C", "S", null, TripTransfer.Type.MINIMUM_TIME, 120),
                tripTransfer("t1", "s1", TripTransfer.Type.NOT_POSSIBLE, 0),
                tripTransfer("u", "s2", TripTransfer.Type.NOT_POSSIBLE, 0),
                tripTransfer("t2", "s3", TripTransfer.Type.IN_SEAT, 0),
                new TripTransfer("C", null, "t2", "C", null, null, TripTransfer.Type.MINIMUM_TIME, 1500));
        // realtime trips of both parts of route R, and of route S on other days than some of R
        Map<String, int[]> realtimeTrips = new TreeMap<>(
                Map.of(realtimeTripId("t1", DAY), new int[]{603, 613, 623}, realtimeTripId("u", DAY),
                        new int[]{597, 617, 630}, realtimeTripId("t2", DAY.minusDays(1)), new int[]{631, 641, 651},
                        realtimeTripId("t1", DAY.plusDays(1)), new int[]{600, 618, 629}, realtimeTripId("s1", DAY),
                        new int[]{626, 636}, realtimeTripId("s2", DAY.plusDays(1)), new int[]{659, 669},
                        realtimeTripId("s3", DAY.minusDays(1)), new int[]{686, 696}));
        Map<String, Set<LocalDate>> daysOff = new HashMap<>();
        realtimeTrips.keySet()
                .forEach(
                        id -> daysOff.computeIfAbsent(scheduledTripOf(id), _ -> new HashSet<>()).add(serviceDayOf(id)));
        daysOff.computeIfAbsent("s2", _ -> new HashSet<>()).add(DAY);

        RaptorRouter router = buildSplit(RaptorConfig.defaults(), tripTransfers, Map.of());
        RealtimeLayer.Builder layer = router.realtimeLayerBuilder();
        realtimeTrips.forEach((id, minutes) -> {
            String tripId = scheduledTripOf(id);
            List<String> stops = routeOf(tripId).equals("R") ? ROUTE_R : ROUTE_S;
            layer.addTrip(id, routeOf(tripId), tripId, serviceDayOf(id), BUS, false, false);
            for (int i = 0; i < stops.size(); i++) {
                layer.addStopTime(id, stops.get(i), minutes[i] * 60, minutes[i] * 60, true, true);
            }
        });
        layer.switchOff("S", "s2", DAY);
        RaptorConfig rebuiltConfig = RaptorConfig.builder()
                .maskProvider(new RealtimeTripMasker(daysOff, realtimeTrips.keySet()))
                .build();
        RaptorRouter rebuilt = buildSplit(rebuiltConfig, withRealtimeTrips(tripTransfers, realtimeTrips.keySet()),
                realtimeTrips);

        assertThat(router.getLookup().routes().get("R")).hasSize(2);
        assertThat(answers(router.withRealtime(layer.build()))).isEqualTo(answers(rebuilt))
                .isNotEqualTo(answers(router));
    }

    @Test
    void equallyFastTrips_ofTheRouteOrderedFirstAsInARouterBuiltWithTheRealtimeTrips_areTaken() {
        // the routes are ordered by the departure of their first trip and then by id: R0 before R@realtime, RA after
        assertThat(tripsOfEquallyFastTrips("R0")).containsExactly("other");
        assertThat(tripsOfEquallyFastTrips("RA")).containsExactly("r@realtime");
    }

    @Test
    void emptyLayer_hasNoServiceDays() {
        assertThat(RealtimeLayer.NONE.getServiceDays()).isEmpty();
        assertThat(router.realtimeLayerBuilder().build().getServiceDays()).isEmpty();
    }

    /**
     * Runs the trips of a router built with realtime trips: a realtime trip on its service day only, a scheduled trip
     * on the days it does not run as a realtime trip or switched off.
     */
    private static final class RealtimeTripMasker implements RaptorTripMaskProvider {

        private final Map<String, Set<LocalDate>> daysOff;
        private final Set<String> realtimeTrips;
        private Map<String, String[]> tripIds = Map.of();

        private RealtimeTripMasker(Map<String, Set<LocalDate>> daysOff, Set<String> realtimeTrips) {
            this.daysOff = daysOff;
            this.realtimeTrips = realtimeTrips;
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
            Map<String, RouteTripMask> tripMasks = new HashMap<>();
            tripIds.forEach((routeId, trips) -> {
                boolean[] tripMask = new boolean[trips.length];
                for (int i = 0; i < trips.length; i++) {
                    tripMask[i] = realtimeTrips.contains(trips[i]) ? serviceDayOf(trips[i]).equals(
                            date) : !daysOff.getOrDefault(trips[i], Set.of()).contains(date);
                }
                tripMasks.put(routeId, new RouteTripMask(tripMask));
            });
            return new DayTripMask(getServiceIdForDate(date), date, tripMasks);
        }
    }

    /**
     * Runs all trips on the dates it has a service id for, and none on other dates.
     */
    private static final class ServicesByDate implements RaptorTripMaskProvider {

        private final Map<LocalDate, String> serviceIds;
        private Map<String, String[]> tripIds = Map.of();

        private ServicesByDate(Map<LocalDate, String> serviceIds) {
            this.serviceIds = serviceIds;
        }

        @Override
        public void setTripIds(Map<String, String[]> routeTripIds) {
            this.tripIds = routeTripIds;
        }

        @Override
        public String getServiceIdForDate(LocalDate date) {
            return serviceIds.getOrDefault(date, "none");
        }

        @Override
        public DayTripMask getDayTripMask(LocalDate date, QueryConfig queryConfig) {
            Map<String, RouteTripMask> tripMasks = new HashMap<>();
            tripIds.forEach((routeId, trips) -> {
                boolean[] tripMask = new boolean[trips.length];
                Arrays.fill(tripMask, serviceIds.containsKey(date));
                tripMasks.put(routeId, new RouteTripMask(tripMask));
            });
            return new DayTripMask(getServiceIdForDate(date), date, tripMasks);
        }
    }
}
