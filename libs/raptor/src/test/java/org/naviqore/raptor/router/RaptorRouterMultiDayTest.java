package org.naviqore.raptor.router;

import lombok.NoArgsConstructor;
import lombok.Setter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.naviqore.raptor.Connection;
import org.naviqore.raptor.QueryConfig;
import org.naviqore.raptor.RaptorAlgorithm;
import org.naviqore.raptor.TimeType;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test class for the RaptorRouter with multi-day schedules.
 */
@ExtendWith(RaptorRouterTestExtension.class)
public class RaptorRouterMultiDayTest {

    private static final String STOP_A = "A";
    private static final String STOP_G = "G";
    private static final String STOP_Q = "Q";

    private static final OffsetDateTime REFERENCE_DAY = RaptorRouterTestBuilder.DEFAULT_REFERENCE_DATE.atStartOfDay(
            RaptorRouterTestBuilder.DEFAULT_ZONE_ID).toOffsetDateTime();
    private static final OffsetDateTime PREVIOUS_DAY = REFERENCE_DAY.minusDays(1);
    private static final OffsetDateTime NEXT_DAY = REFERENCE_DAY.plusDays(1);

    /**
     * Convert UTC results from Router back to the Test's Local Zone
     */
    private static LocalDate toLocalZoneDate(OffsetDateTime dateTime) {
        return dateTime.atZoneSameInstant(RaptorRouterTestBuilder.DEFAULT_ZONE_ID).toLocalDate();
    }

    @NoArgsConstructor
    static class RoutePerDayMasker implements RaptorTripMaskProvider {
        final Map<LocalDate, Set<String>> blockedRoutes = new HashMap<>();
        @Setter
        Map<String, String[]> tripIds = null;
        @Setter
        int dayStartHour = 0;
        @Setter
        int dayEndHour = 24;

        void deactivateRouteOnDate(String routeId, LocalDate date) {
            String forwardRouteId = routeId + "-F";
            String reverseRouteId = routeId + "-R";
            blockedRoutes.computeIfAbsent(date, _ -> new HashSet<>()).add(forwardRouteId);
            blockedRoutes.get(date).add(reverseRouteId);
        }

        @Override
        public String getServiceIdForDate(LocalDate date) {
            return date.toString();
        }

        @Override
        public DayTripMask getDayTripMask(LocalDate date, QueryConfig queryConfig) {

            Set<String> blockedRouteIds = blockedRoutes.getOrDefault(date, Set.of());

            Map<String, RouteTripMask> tripMasks = new HashMap<>();
            for (Map.Entry<String, String[]> entry : tripIds.entrySet()) {
                String routeId = entry.getKey();
                String[] tripIds = entry.getValue();
                if (blockedRouteIds.contains(routeId)) {
                    tripMasks.put(routeId, new RouteTripMask(new boolean[tripIds.length]));
                } else {
                    boolean[] tripMask = new boolean[tripIds.length];
                    for (int i = 0; i < tripIds.length; i++) {
                        tripMask[i] = true;
                    }
                    tripMasks.put(routeId, new RouteTripMask(tripMask));
                }
            }

            return new DayTripMask(getServiceIdForDate(date), date, tripMasks);
        }
    }

    /**
     * Runs each trip on one service day only.
     */
    static class TripPerDayMasker implements RaptorTripMaskProvider {

        private final Map<String, LocalDate> serviceDayOfTrip;
        private Map<String, String[]> tripIds = Map.of();

        TripPerDayMasker(Map<String, LocalDate> serviceDayOfTrip) {
            this.serviceDayOfTrip = serviceDayOfTrip;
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
                    tripMask[i] = date.equals(serviceDayOfTrip.get(trips[i]));
                }
                tripMasks.put(routeId, new RouteTripMask(tripMask));
            });

            return new DayTripMask(getServiceIdForDate(date), date, tripMasks);
        }
    }

    @Nested
    class PreviousDay {
        @Test
        void findDepartureConnectionFromPreviousDayService(RaptorRouterTestBuilder builder) {

            RaptorAlgorithm multiDayRaptor = builder.withAddRoute1_AG()
                    .withMaxDaysToScan(3)
                    .withServiceDayRange(5, 26)
                    .build();
            RaptorAlgorithm singleDayRaptor = builder.withMaxDaysToScan(1).withServiceDayRange(5, 26).build();

            // connection from A to G should leave at 00:00 am. (this trip is part of the previous day service)
            List<Connection> multiDayConnections = RaptorRouterTestHelpers.routeEarliestArrival(multiDayRaptor, STOP_A,
                    STOP_G, REFERENCE_DAY);
            // connection from A to G should leave at 05:00 am. (this trip is part of the reference day service)
            List<Connection> singleDayConnections = RaptorRouterTestHelpers.routeEarliestArrival(singleDayRaptor,
                    STOP_A, STOP_G, REFERENCE_DAY);

            assertEquals(1, multiDayConnections.size());
            Connection connection = multiDayConnections.getFirst();
            RaptorRouterTestHelpers.assertEarliestArrivalConnection(connection, STOP_A, STOP_G, REFERENCE_DAY, 0, 0, 1,
                    multiDayRaptor);
            assertEquals(REFERENCE_DAY.toInstant(), connection.getDepartureTime().toInstant());
            assertEquals(1, singleDayConnections.size());
            Connection singleDayConnection = singleDayConnections.getFirst();
            RaptorRouterTestHelpers.assertEarliestArrivalConnection(singleDayConnection, STOP_A, STOP_G, REFERENCE_DAY,
                    0, 0, 1, multiDayRaptor);
            assertEquals(REFERENCE_DAY.plusHours(5).toInstant(), singleDayConnection.getDepartureTime().toInstant());
        }

        @Test
        void findArrivalConnectionFromPreviousDayService(RaptorRouterTestBuilder builder) {
            RaptorAlgorithm multiDayRaptor = builder.withAddRoute1_AG()
                    .withMaxDaysToScan(3)
                    .withServiceDayRange(5, 26)
                    .build();
            RaptorAlgorithm singleDayRaptor = builder.withMaxDaysToScan(1).withServiceDayRange(5, 26).build();

            OffsetDateTime requestedArrivalTime = REFERENCE_DAY.plusMinutes(5);

            // connection from A to G should arrive at 00:05 am. (this trip is part of the previous day service)
            List<Connection> multiDayConnections = RaptorRouterTestHelpers.routeLatestDeparture(multiDayRaptor, STOP_A,
                    STOP_G, requestedArrivalTime);
            // connection from A to G should not be possible if only the reference day is considered
            List<Connection> singleDayConnections = RaptorRouterTestHelpers.routeLatestDeparture(singleDayRaptor,
                    STOP_A, STOP_G, requestedArrivalTime);

            assertEquals(1, multiDayConnections.size());
            assertEquals(0, singleDayConnections.size());
            Connection connection = multiDayConnections.getFirst();
            RaptorRouterTestHelpers.assertLatestDepartureConnection(connection, STOP_A, STOP_G, requestedArrivalTime, 0,
                    0, 1, multiDayRaptor);
            assertEquals(requestedArrivalTime.toInstant(), connection.getArrivalTime().toInstant());
            assertEquals(PREVIOUS_DAY.toLocalDate(), toLocalZoneDate(connection.getDepartureTime()));
        }
    }

    @Nested
    class NextDay {

        @Test
        void findConnectionUsingNextDayService(RaptorRouterTestBuilder builder) {
            int startOfDay = 5;
            int endOfDay = 20;

            // service runs only until 20:00!
            RaptorAlgorithm raptor = builder.withAddRoute1_AG()
                    .withMaxDaysToScan(3)
                    .withServiceDayRange(startOfDay, endOfDay)
                    .build();

            // departure time is 22:00 hence the connection from A to G should leave at the start of the next service
            // day
            OffsetDateTime departureTime = REFERENCE_DAY.plusHours(22);

            // connection from A to G should leave at 00:00 am. (this trip is part of the next day service)
            List<Connection> connections = RaptorRouterTestHelpers.routeEarliestArrival(raptor, STOP_A, STOP_G,
                    departureTime);

            assertEquals(1, connections.size());
            Connection connection = connections.getFirst();
            RaptorRouterTestHelpers.assertEarliestArrivalConnection(connection, STOP_A, STOP_G, departureTime, 0, 0, 1,
                    raptor);
            assertEquals(NEXT_DAY.plusHours(startOfDay).toInstant(), connection.getDepartureTime().toInstant());

            // confirm that this connection is not possible with 1 service day only
            RaptorAlgorithm raptorWithLessDays = builder.withMaxDaysToScan(1)
                    .withServiceDayRange(startOfDay, endOfDay)
                    .build();
            List<Connection> connectionsWithLessDays = RaptorRouterTestHelpers.routeEarliestArrival(raptorWithLessDays,
                    STOP_A, STOP_G, departureTime);
            assertEquals(0, connectionsWithLessDays.size());
        }

        @Test
        void foldInitialWalkIntoTripOfNextDayService(RaptorRouterTestBuilder builder) {
            int startOfDay = 5;
            int endOfDay = 22;

            // route 1 runs on the next day only, and A and B are a walk apart
            RoutePerDayMasker tripMaskProvider = new RoutePerDayMasker();
            tripMaskProvider.deactivateRouteOnDate("R1", PREVIOUS_DAY.toLocalDate());
            tripMaskProvider.deactivateRouteOnDate("R1", REFERENCE_DAY.toLocalDate());

            RaptorAlgorithm raptor = builder.withAddRoute1_AG()
                    .withAddTransfer(STOP_A, "B", 1)
                    .withMaxDaysToScan(3)
                    .withTripMaskProvider(tripMaskProvider)
                    .withServiceDayRange(startOfDay, endOfDay)
                    .build();

            // the router walks from A to B and boards the first trip of the next day there; folding the walk into the
            // ride must board that trip at A on the next day as well, not at its time of day on the reference day
            OffsetDateTime departureTime = REFERENCE_DAY.plusHours(4);
            List<Connection> connections = RaptorRouterTestHelpers.routeEarliestArrival(raptor, STOP_A, STOP_G,
                    departureTime);

            assertEquals(1, connections.size());
            Connection connection = connections.getFirst();
            RaptorRouterTestHelpers.assertEarliestArrivalConnection(connection, STOP_A, STOP_G, departureTime, 0, 0, 1,
                    raptor);
            assertEquals(NEXT_DAY.plusHours(startOfDay).toInstant(), connection.getDepartureTime().toInstant());
        }

    }

    @Nested
    class MultiDay {

        @Test
        void findConnectionUsingTwoServiceDays(RaptorRouterTestBuilder builder) {

            int startOfDay = 6;
            int endOfDay = 22;

            OffsetDateTime departureTime = REFERENCE_DAY.plusHours(16);

            RoutePerDayMasker tripMaskProvider = new RoutePerDayMasker();
            tripMaskProvider.setDayStartHour(startOfDay);
            tripMaskProvider.setDayEndHour(endOfDay);
            tripMaskProvider.deactivateRouteOnDate("R3", REFERENCE_DAY.toLocalDate());
            tripMaskProvider.deactivateRouteOnDate("R1", NEXT_DAY.toLocalDate());

            RaptorAlgorithm raptor = builder.withAddRoute1_AG()
                    .withAddRoute3_MQ()
                    .withAddTransfer1_ND()
                    .withMaxDaysToScan(3)
                    .withTripMaskProvider(tripMaskProvider)
                    .withServiceDayRange(startOfDay, endOfDay)
                    .build();

            // connection from A to D should leave at 16:00 pm of reference day. Walk transfer to N should happen right
            // after arrival at D. The next trip from N to Q will only be running on the next day.
            List<Connection> connections = RaptorRouterTestHelpers.routeEarliestArrival(raptor, STOP_A, STOP_Q,
                    departureTime);

            assertEquals(1, connections.size());
            Connection connection = connections.getFirst();
            RaptorRouterTestHelpers.assertEarliestArrivalConnection(connection, STOP_A, STOP_Q, departureTime, 0, 1, 2,
                    raptor);
            assertTrue(connection.getDepartureTime().isBefore(REFERENCE_DAY.plusHours(endOfDay)));
            assertTrue(connection.getArrivalTime().isAfter(NEXT_DAY.plusHours(startOfDay)));
        }

        @Test
        void findConnectionUsingFiveServiceDays(RaptorRouterTestBuilder builder) {

            int startOfDay = 6;
            int endOfDay = 22;

            int numDaysInFuture = 5;

            OffsetDateTime departureTime = REFERENCE_DAY.plusHours(16);

            RoutePerDayMasker tripMaskProvider = new RoutePerDayMasker();
            tripMaskProvider.setDayStartHour(startOfDay);
            tripMaskProvider.setDayEndHour(endOfDay);

            // deactivate all days except for the day "numDaysInFuture" days in the future
            for (int i = -1; i < numDaysInFuture; i++) {
                tripMaskProvider.deactivateRouteOnDate("R1", REFERENCE_DAY.plusDays(i).toLocalDate());
            }

            RaptorAlgorithm raptor = builder.withAddRoute1_AG()
                    .withMaxDaysToScan(numDaysInFuture + 2) // +2 for reference day and previous day
                    .withTripMaskProvider(tripMaskProvider)
                    .withServiceDayRange(startOfDay, endOfDay)
                    .build();

            // connection from A to G should leave at start of day of 5th day in the future, since that will be the
            // first active trip on this connection.
            List<Connection> connections = RaptorRouterTestHelpers.routeEarliestArrival(raptor, STOP_A, STOP_G,
                    departureTime);

            assertEquals(1, connections.size());
            Connection connection = connections.getFirst();
            RaptorRouterTestHelpers.assertEarliestArrivalConnection(connection, STOP_A, STOP_G, departureTime, 0, 0, 1,
                    raptor);
            assertEquals(REFERENCE_DAY.plusDays(numDaysInFuture).plusHours(startOfDay).toInstant(),
                    connection.getDepartureTime().toInstant());
            assertTrue(
                    connection.getArrivalTime().isAfter(REFERENCE_DAY.plusDays(numDaysInFuture).plusHours(startOfDay)));

            // confirm that no connection is found if the raptor is built with fewer days to scan
            RaptorAlgorithm raptorWithLessDays = builder.withMaxDaysToScan(numDaysInFuture + 1) // one day less
                    .withServiceDayRange(startOfDay, endOfDay).build();
            List<Connection> connectionsWithLessDays = RaptorRouterTestHelpers.routeEarliestArrival(raptorWithLessDays,
                    STOP_A, STOP_G, departureTime);
            assertEquals(0, connectionsWithLessDays.size());

        }

    }

    /**
     * A route from A to B whose trips of two service days overlap: the trip of the previous day leaves A at 25:30,
     * which is 01:30 on the reference day, and the trip of the reference day leaves A at 00:30. Both take 15 minutes.
     */
    @Nested
    class OverlappingServiceDays {

        private static final String STOP_B = "B";

        private RaptorAlgorithm raptor;

        @BeforeEach
        void setUp() {
            TripPerDayMasker tripMaskProvider = new TripPerDayMasker(
                    Map.of("previous-day", PREVIOUS_DAY.toLocalDate(), "reference-day", REFERENCE_DAY.toLocalDate()));
            RaptorRouterBuilder builder = RaptorRouter.builder(
                    RaptorConfig.builder().daysToScan(3).maskProvider(tripMaskProvider).build());
            builder.addStop(STOP_A).addStop(STOP_B);
            builder.addRoute("R", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of(STOP_A, STOP_B));
            builder.addTrip("previous-day", "R").addTrip("reference-day", "R");
            builder.addStopTime("R", "previous-day", 0, STOP_A, (25 * 60 + 30) * 60, (25 * 60 + 30) * 60);
            builder.addStopTime("R", "previous-day", 1, STOP_B, (25 * 60 + 45) * 60, (25 * 60 + 45) * 60);
            builder.addStopTime("R", "reference-day", 0, STOP_A, 30 * 60, 30 * 60);
            builder.addStopTime("R", "reference-day", 1, STOP_B, 45 * 60, 45 * 60);
            raptor = builder.build();
        }

        @Test
        void findEarliestTripOfBothServiceDays() {
            // the trip of the previous day is scanned first, but leaves an hour after the trip of the reference day
            List<Connection> connections = RaptorRouterTestHelpers.routeEarliestArrival(raptor, STOP_A, STOP_B,
                    REFERENCE_DAY.plusMinutes(15));

            assertEquals(1, connections.size());
            assertEquals(REFERENCE_DAY.plusMinutes(30).toInstant(),
                    connections.getFirst().getDepartureTime().toInstant());
        }

        @Test
        void findLatestTripOfBothServiceDays() {
            // the trip of the reference day is scanned first, but arrives an hour before the trip of the previous day
            List<Connection> connections = RaptorRouterTestHelpers.routeLatestDeparture(raptor, STOP_A, STOP_B,
                    REFERENCE_DAY.plusHours(1).plusMinutes(50));

            assertEquals(1, connections.size());
            assertEquals(REFERENCE_DAY.plusHours(1).plusMinutes(30).toInstant(),
                    connections.getFirst().getDepartureTime().toInstant());
        }

        @Test
        void findTripOfReferenceDayAlthoughTripOfPreviousDayArrivesLater() {
            // only the trip of the reference day arrives in time, the earliest trip of the previous day arrives later
            List<Connection> connections = RaptorRouterTestHelpers.routeLatestDeparture(raptor, STOP_A, STOP_B,
                    REFERENCE_DAY.plusMinutes(50));

            assertEquals(1, connections.size());
            assertEquals(REFERENCE_DAY.plusMinutes(30).toInstant(),
                    connections.getFirst().getDepartureTime().toInstant());
        }
    }

    /**
     * Trips of two service days that are not in the order of their times at every stop: a route from B to D runs every
     * day after midnight, as a trip of the day before and as a trip of the day, and a route from D to T leaves D at
     * 00:17 and reaches T at 00:25. D takes two minutes to change.
     */
    @Nested
    class ServiceDaysOutOfOrder {

        private static final String STOP_B = "B";
        private static final String STOP_D = "D";
        private static final String STOP_T = "T";

        /**
         * @param dayBefore when the trip of the day before leaves B and reaches D, in minutes after midnight.
         * @param day       when the trip of the day does.
         */
        private static RaptorAlgorithm build(int[] dayBefore, int[] day) {
            RaptorRouterBuilder builder = RaptorRouter.builder(RaptorConfig.builder().daysToScan(3).build());
            builder.addStop(STOP_B).addStop(STOP_D).addStop(STOP_T);
            builder.addRoute("X", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of(STOP_B, STOP_D));
            builder.addTrip("day-before", "X").addTrip("day", "X");
            List<String> stops = List.of(STOP_B, STOP_D);
            for (int i = 0; i < stops.size(); i++) {
                int late = (24 * 60 + dayBefore[i]) * 60;
                builder.addStopTime("X", "day-before", i, stops.get(i), late, late);
                builder.addStopTime("X", "day", i, stops.get(i), day[i] * 60, day[i] * 60);
            }
            builder.addRoute("Y", RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of(STOP_D, STOP_T));
            builder.addTrip("onward", "Y");
            builder.addStopTime("Y", "onward", 0, STOP_D, 17 * 60, 17 * 60);
            builder.addStopTime("Y", "onward", 1, STOP_T, 25 * 60, 25 * 60);
            builder.addTransfer(STOP_D, STOP_D, 120);
            return builder.build();
        }

        private static void assertRidesTheTripOfTheDay(RaptorAlgorithm raptor) {
            List<Connection> connections = RaptorRouterTestHelpers.routeEarliestArrival(raptor, STOP_B, STOP_T,
                    NEXT_DAY.plusMinutes(5));

            assertEquals(1, connections.size());
            assertEquals("day", connections.getFirst().getRouteLegs().getFirst().getTripId());
            assertEquals(NEXT_DAY.plusMinutes(10).toInstant(), connections.getFirst().getDepartureTime().toInstant());
            assertEquals(NEXT_DAY.plusMinutes(25).toInstant(), connections.getFirst().getArrivalTime().toInstant());
        }

        /**
         * Asserts that the trip of the day is taken from B to D, leaving at a time or later as well as arriving by a
         * time.
         *
         * @param departure when the trip of the day leaves B.
         */
        private static void assertRidesTheTripOfTheDay(RaptorAlgorithm raptor, OffsetDateTime earliestDeparture,
                                                       OffsetDateTime latestArrival, OffsetDateTime departure) {
            List<Connection> departing = RaptorRouterTestHelpers.routeEarliestArrival(raptor, STOP_B, STOP_D,
                    earliestDeparture);
            List<Connection> arriving = RaptorRouterTestHelpers.routeLatestDeparture(raptor, STOP_B, STOP_D,
                    latestArrival);

            for (List<Connection> connections : List.of(departing, arriving)) {
                assertEquals(1, connections.size());
                assertEquals("day", connections.getFirst().getRouteLegs().getFirst().getTripId());
                assertEquals(departure.toInstant(), connections.getFirst().getDepartureTime().toInstant());
            }
        }

        @Test
        void findFasterOfTripsOfTwoServiceDaysDepartingTogether() {
            // both leave B at 00:10; the trip of the day reaches D at 00:15, in time to change, the other at 00:20
            assertRidesTheTripOfTheDay(build(new int[]{10, 20}, new int[]{10, 15}));
        }

        @Test
        void findTripOfTheDayOvertakingTheTripOfTheDayBefore() {
            // the trip of the day before leaves B at 00:08 and reaches D at 00:20, the trip of the day leaves at 00:10
            // and reaches D at 00:15, in time to change
            assertRidesTheTripOfTheDay(build(new int[]{8, 20}, new int[]{10, 15}));
        }

        @Test
        void findLaterOfTripsOfTwoServiceDaysArrivingTogether() {
            // both reach D at 00:15; the trip of the day before leaves B at 00:08, the trip of the day at 00:05
            RaptorAlgorithm raptor = build(new int[]{8, 15}, new int[]{5, 15});

            List<Connection> connections = RaptorRouterTestHelpers.routeLatestDeparture(raptor, STOP_B, STOP_D,
                    NEXT_DAY.plusMinutes(15));

            assertEquals(1, connections.size());
            assertEquals("day-before", connections.getFirst().getRouteLegs().getFirst().getTripId());
            assertEquals(NEXT_DAY.plusMinutes(8).toInstant(), connections.getFirst().getDepartureTime().toInstant());
        }

        @Test
        void findTripOfTheDayOvertakingTheTripOfTheDayBeforeAsDaylightSavingTimeStarts() {
            // the day begins 23 hours after the day before: its trip leaves B at 03:05 and reaches D at 03:15, the trip
            // of the day before leaves at 26:00, which is 03:00 on the clocks set forward, and reaches D at 03:30
            RaptorAlgorithm raptor = build(new int[]{120, 150}, new int[]{185, 195});

            OffsetDateTime time = OffsetDateTime.parse("2026-03-29T03:00+02:00");
            assertRidesTheTripOfTheDay(raptor, time, time.plusMinutes(30), time.plusMinutes(5));
        }

        @Test
        void findTripOfTheDayOvertakingTheTripOfTheDayBeforeAsDaylightSavingTimeEnds() {
            // the day begins 25 hours after the day before, at 01:00 on the clocks not yet set back: its trip leaves B
            // at 00:30, which is 01:30 on them, and reaches D at 01:40, the trip of the day before leaves at 25:00,
            // which is 01:00, and reaches D at 02:30
            RaptorAlgorithm raptor = build(new int[]{60, 150}, new int[]{30, 40});

            OffsetDateTime time = OffsetDateTime.parse("2026-10-25T01:00+02:00");
            assertRidesTheTripOfTheDay(raptor, time, time.plusMinutes(90), time.plusMinutes(30));
        }
    }

    /**
     * A range query scans the days its time window reaches: a route from A to B runs daily at 08:00 and takes 30
     * minutes, a fast one only on the third day after the reference day at 09:00 and takes 10 minutes, and a route from
     * A to C runs daily at 00:30 and 23:30 and takes 10 minutes.
     */
    @Nested
    class TimeWindowsOfSeveralDays {

        private static final String STOP_B = "B";
        private static final String STOP_C = "C";
        private static final Duration WEEK = Duration.ofDays(7);
        private static final LocalDate FAST_DAY = REFERENCE_DAY.toLocalDate().plusDays(3);

        private final DateRecordingMasker masker = new DateRecordingMasker();

        private static void addTrip(RaptorRouterBuilder builder, String routeId, String to, int minute, int minutes) {
            builder.addRoute(routeId, RaptorRouterTestBuilder.DEFAULT_ZONE_ID, List.of(STOP_A, to));
            builder.addTrip(routeId + "-0", routeId);
            builder.addStopTime(routeId, routeId + "-0", 0, STOP_A, minute * 60, minute * 60);
            builder.addStopTime(routeId, routeId + "-0", 1, to, (minute + minutes) * 60, (minute + minutes) * 60);
        }

        private static List<LocalDateTime> departures(List<Connection> connections) {
            return connections.stream()
                    .map(connection -> connection.getDepartureTime()
                            .atZoneSameInstant(RaptorRouterTestBuilder.DEFAULT_ZONE_ID)
                            .toLocalDateTime())
                    .sorted()
                    .toList();
        }

        /**
         * The departures from A on each day of the week from the reference day: at 08:00, and on the day of the fast
         * trip at 09:00 too.
         */
        private static List<LocalDateTime> departuresOfTheWeek() {
            List<LocalDateTime> departures = new ArrayList<>();
            for (int day = 0; day < 7; day++) {
                LocalDate date = REFERENCE_DAY.toLocalDate().plusDays(day);
                departures.add(date.atTime(8, 0));
                if (date.equals(FAST_DAY)) {
                    departures.add(date.atTime(9, 0));
                }
            }
            return departures;
        }

        private RaptorAlgorithm build(int daysToScan) {
            RaptorRouterBuilder builder = RaptorRouter.builder(
                    RaptorConfig.builder().daysToScan(daysToScan).maskProvider(masker).stopTimeCacheSize(20).build());
            builder.addStop(STOP_A).addStop(STOP_B).addStop(STOP_C);
            addTrip(builder, "daily", STOP_B, 8 * 60, 30);
            addTrip(builder, "fast", STOP_B, 9 * 60, 10);
            addTrip(builder, "night", STOP_C, 30, 10);
            builder.addTrip("night-1", "night");
            builder.addStopTime("night", "night-1", 0, STOP_A, (23 * 60 + 30) * 60, (23 * 60 + 30) * 60);
            builder.addStopTime("night", "night-1", 1, STOP_C, (23 * 60 + 40) * 60, (23 * 60 + 40) * 60);
            return builder.build();
        }

        @ParameterizedTest
        @ValueSource(ints = {1, 3})
        void connectionsDepartingOverAWeek(int daysToScan) {
            List<Connection> connections = build(daysToScan).connectionRangeQuery(
                    Map.of(STOP_A, REFERENCE_DAY.plusHours(7)), Map.of(STOP_B, 0), TimeType.DEPARTURE, WEEK,
                    QueryConfig.defaults());

            assertEquals(departuresOfTheWeek(), departures(connections));
        }

        @ParameterizedTest
        @ValueSource(ints = {1, 3})
        void connectionsArrivingOverAWeek(int daysToScan) {
            List<Connection> connections = build(daysToScan).connectionRangeQuery(
                    Map.of(STOP_B, REFERENCE_DAY.plusDays(7).plusHours(7)), Map.of(STOP_A, 0), TimeType.ARRIVAL, WEEK,
                    QueryConfig.defaults());

            assertEquals(departuresOfTheWeek(), departures(connections));
        }

        @ParameterizedTest
        @ValueSource(ints = {1, 3})
        void isolinesOverAWeek_takeTheFastTripOfALaterDay(int daysToScan) {
            RaptorAlgorithm raptor = build(daysToScan);

            Connection departing = raptor.isolineRangeQuery(Map.of(STOP_A, REFERENCE_DAY.plusHours(7)),
                    TimeType.DEPARTURE, WEEK, QueryConfig.defaults()).get(STOP_B);
            Connection arriving = raptor.isolineRangeQuery(Map.of(STOP_B, REFERENCE_DAY.plusDays(7).plusHours(7)),
                    TimeType.ARRIVAL, WEEK, QueryConfig.defaults()).get(STOP_A);

            for (Connection connection : List.of(departing, arriving)) {
                assertEquals(List.of(FAST_DAY.atTime(9, 0)), departures(List.of(connection)));
            }
        }

        @Test
        void windowAcrossMidnight_withOneDayToScan() {
            RaptorAlgorithm raptor = build(1);
            LocalDate nextDay = REFERENCE_DAY.toLocalDate().plusDays(1);
            List<LocalDateTime> expected = List.of(REFERENCE_DAY.toLocalDate().atTime(23, 30), nextDay.atTime(0, 30));

            List<Connection> departing = raptor.connectionRangeQuery(Map.of(STOP_A, REFERENCE_DAY.plusHours(23)),
                    Map.of(STOP_C, 0), TimeType.DEPARTURE, Duration.ofHours(3), QueryConfig.defaults());
            List<Connection> arriving = raptor.connectionRangeQuery(Map.of(STOP_C, NEXT_DAY.plusHours(1)),
                    Map.of(STOP_A, 0), TimeType.ARRIVAL, Duration.ofHours(3), QueryConfig.defaults());

            assertEquals(expected, departures(departing));
            assertEquals(expected, departures(arriving));
        }

        @Test
        void consecutiveWindows_giveTheConnectionsOfTheWeek() {
            RaptorAlgorithm raptor = build(3);
            Duration halfAWeek = WEEK.dividedBy(2);

            for (TimeType timeType : TimeType.values()) {
                boolean departure = timeType == TimeType.DEPARTURE;
                OffsetDateTime start = departure ? REFERENCE_DAY.plusHours(7) : REFERENCE_DAY.plusDays(7).plusHours(7);
                OffsetDateTime middle = departure ? start.plus(halfAWeek) : start.minus(halfAWeek);
                List<Connection> halves = new ArrayList<>();
                for (OffsetDateTime time : List.of(start, middle)) {
                    halves.addAll(
                            departure ? raptor.connectionRangeQuery(Map.of(STOP_A, time), Map.of(STOP_B, 0), timeType,
                                    halfAWeek, QueryConfig.defaults()) : raptor.connectionRangeQuery(
                                    Map.of(STOP_B, time), Map.of(STOP_A, 0), timeType, halfAWeek,
                                    QueryConfig.defaults()));
                }

                assertEquals(departuresOfTheWeek(), departures(halves), timeType.name());
            }
        }

        @ParameterizedTest
        @ValueSource(ints = {1, 3})
        void windowWithinTheDaysScanned_scansNoFurtherDay(int daysToScan) {
            RaptorAlgorithm raptor = build(daysToScan);
            Map<String, OffsetDateTime> source = Map.of(STOP_A, REFERENCE_DAY.plusHours(7));
            Map<String, Integer> target = Map.of(STOP_B, 0);

            raptor.connectionQuery(source, target, TimeType.DEPARTURE, QueryConfig.defaults());
            Set<LocalDate> withoutWindow = masker.takeDates();
            raptor.connectionRangeQuery(source, target, TimeType.DEPARTURE, Duration.ofHours(1),
                    QueryConfig.defaults());
            Set<LocalDate> withWindow = masker.takeDates();
            raptor.connectionRangeQuery(source, target, TimeType.DEPARTURE, WEEK, QueryConfig.defaults());
            Set<LocalDate> withWeek = masker.takeDates();

            assertEquals(withoutWindow, withWindow);
            assertTrue(withWeek.containsAll(withoutWindow));
            assertEquals(withoutWindow.size() + 7, withWeek.size());
        }

        @Test
        void arrivalBeforeTheNextDayBegins_readsNoStopTimesOfIt() {
            // no trip runs before 00:30, so none of the next day by 18:00: an arrival scans the day and the day before,
            // and does not even read the next day
            RaptorAlgorithm raptor = build(3);
            raptor.connectionQuery(Map.of(STOP_B, REFERENCE_DAY.plusHours(18)), Map.of(STOP_A, 0), TimeType.ARRIVAL,
                    QueryConfig.defaults());

            LocalDate day = REFERENCE_DAY.toLocalDate();
            assertEquals(Set.of(day, day.minusDays(1)), masker.takeDates());
        }

        /**
         * Runs the fast route only on its day and records the dates the router asks for.
         */
        private static class DateRecordingMasker extends RoutePerDayMasker {

            private final Set<LocalDate> dates = new HashSet<>();

            Set<LocalDate> takeDates() {
                Set<LocalDate> taken = Set.copyOf(dates);
                dates.clear();
                return taken;
            }

            @Override
            public String getServiceIdForDate(LocalDate date) {
                dates.add(date);
                return super.getServiceIdForDate(date);
            }

            @Override
            public DayTripMask getDayTripMask(LocalDate date, QueryConfig queryConfig) {
                DayTripMask mask = super.getDayTripMask(date, queryConfig);
                if (!date.equals(FAST_DAY)) {
                    mask.tripMask().put("fast", new RouteTripMask(new boolean[1]));
                }
                return mask;
            }
        }
    }

    /**
     * A time gives the same answer in whatever offset it is written: shortly after midnight in Zurich, it is still on
     * the day before in UTC, and shortly before midnight, it is already on the next day in an offset east of Zurich. A
     * route from A to B leaves A at 00:31 and at 23:31 and takes 20 minutes, in the summer of 2026, when Zurich is two
     * hours ahead of UTC.
     */
    @Nested
    class QueryTimeInAnyOffset {

        private static final String STOP_B = "B";
        private static final ZoneId ZURICH = RaptorRouterTestBuilder.DEFAULT_ZONE_ID;
        private static final LocalDate DAY = LocalDate.of(2026, 8, 18);
        private static final int[] NIGHT_AND_EVENING = {31, 23 * 60 + 31};
        private static final int RIDE = 20;

        /**
         * Builds the route running every day.
         *
         * @param departures when the trips of the route leave A, in minutes after midnight.
         */
        private static RaptorAlgorithm build(int daysToScan, int... departures) {
            return build(daysToScan, LocalDate.MIN, LocalDate.MAX, departures);
        }

        /**
         * @param first      the first day the route runs.
         * @param last       the last day the route runs.
         * @param departures when the trips of the route leave A, in minutes after midnight.
         */
        private static RaptorAlgorithm build(int daysToScan, LocalDate first, LocalDate last, int... departures) {
            RaptorConfig config = RaptorConfig.builder()
                    .daysToScan(daysToScan)
                    .maskProvider(new ValidityMasker(first, last))
                    .build();
            RaptorRouterBuilder builder = RaptorRouter.builder(config);
            builder.addStop(STOP_A).addStop(STOP_B);
            builder.addRoute("R", ZURICH, List.of(STOP_A, STOP_B));
            for (int departure : departures) {
                String tripId = "R-" + departure;
                builder.addTrip(tripId, "R");
                builder.addStopTime("R", tripId, 0, STOP_A, departure * 60, departure * 60);
                builder.addStopTime("R", tripId, 1, STOP_B, (departure + RIDE) * 60, (departure + RIDE) * 60);
            }
            return builder.build();
        }

        /**
         * A time written in the offset of Zurich, in UTC and in an offset east of Zurich.
         */
        private static List<OffsetDateTime> inEveryOffset(LocalDateTime time) {
            OffsetDateTime inZurich = time.atZone(ZURICH).toOffsetDateTime();
            return List.of(inZurich, inZurich.withOffsetSameInstant(ZoneOffset.UTC),
                    inZurich.withOffsetSameInstant(ZoneOffset.ofHours(3)));
        }

        /**
         * The departures from A, in Zurich, of the connections from A to B that a query finds, or of the connection to
         * the other stop of an isoline.
         *
         * @param window the time window in minutes, 0 for a query without one.
         */
        private static List<LocalDateTime> departures(RaptorAlgorithm raptor, boolean isolines, TimeType timeType,
                                                      OffsetDateTime time, int window) {
            boolean departing = timeType == TimeType.DEPARTURE;
            Map<String, OffsetDateTime> sourceStops = Map.of(departing ? STOP_A : STOP_B, time);
            Map<String, Integer> targetStops = Map.of(departing ? STOP_B : STOP_A, 0);
            Duration timeWindow = Duration.ofMinutes(window);
            QueryConfig config = QueryConfig.defaults();

            Collection<Connection> connections;
            if (isolines && window == 0) {
                connections = raptor.isolineQuery(sourceStops, timeType, config).values();
            } else if (isolines) {
                connections = raptor.isolineRangeQuery(sourceStops, timeType, timeWindow, config).values();
            } else if (window == 0) {
                connections = raptor.connectionQuery(sourceStops, targetStops, timeType, config);
            } else {
                connections = raptor.connectionRangeQuery(sourceStops, targetStops, timeType, timeWindow, config);
            }

            return connections.stream()
                    .map(connection -> connection.getDepartureTime().atZoneSameInstant(ZURICH).toLocalDateTime())
                    .toList();
        }

        /**
         * Asserts that a query at a time finds the trip leaving A at a departure, in every offset the time is written
         * in.
         */
        private static void assertDepartsInEveryOffset(RaptorAlgorithm raptor, boolean isolines, TimeType timeType,
                                                       LocalDateTime time, int window, LocalDateTime departure) {
            for (OffsetDateTime written : inEveryOffset(time)) {
                assertEquals(List.of(departure), departures(raptor, isolines, timeType, written, window),
                        written.toString());
            }
        }

        /**
         * Asserts that a time window over the night daylight saving time starts, an hour shorter than others, reaches
         * the day it reaches in Zurich: arriving by 03:05 on Sunday 29 March 2026 within three hours reaches back to
         * 23:05 on Saturday, and leaving from 00:20 on Sunday within 23 hours reaches 00:20 on Monday. The route runs
         * only on that day, leaving A at 23:35 on Saturday or at 00:10 on Monday.
         */
        private static void assertWindowOverTheShortNight(boolean isolines, TimeType timeType, int daysToScan) {
            boolean departing = timeType == TimeType.DEPARTURE;
            LocalDate sunday = LocalDate.of(2026, 3, 29);
            LocalDateTime time = departing ? sunday.atTime(0, 20) : sunday.atTime(3, 5);
            LocalDateTime departure = departing ? sunday.plusDays(1).atTime(0, 10) : sunday.minusDays(1).atTime(23, 35);
            LocalDate day = departure.toLocalDate();
            RaptorAlgorithm raptor = build(daysToScan, day, day, departure.getHour() * 60 + departure.getMinute());
            assertDepartsInEveryOffset(raptor, isolines, timeType, time, departing ? 23 * 60 : 3 * 60, departure);
        }

        @ParameterizedTest(name = "{0}, a window of {1} minutes, {2} days to scan")
        @CsvSource({"DEPARTURE, 0, 1", "DEPARTURE, 0, 3", "DEPARTURE, 30, 1", "DEPARTURE, 30, 3", "ARRIVAL, 0, 1",
                "ARRIVAL, 0, 3", "ARRIVAL, 30, 1", "ARRIVAL, 30, 3"})
        void connectionsShortlyAfterMidnight(TimeType timeType, int window, int daysToScan) {
            // leaving A from 00:20 or arriving at B by 00:52: the trip of the day leaving at 00:31
            LocalDateTime time = DAY.atTime(0, timeType == TimeType.DEPARTURE ? 20 : 52);
            assertDepartsInEveryOffset(build(daysToScan, NIGHT_AND_EVENING), false, timeType, time, window,
                    DAY.atTime(0, 31));
        }

        @ParameterizedTest(name = "{0}, a window of {1} minutes, {2} days to scan")
        @CsvSource({"DEPARTURE, 0, 1", "DEPARTURE, 0, 3", "DEPARTURE, 30, 1", "DEPARTURE, 30, 3", "ARRIVAL, 0, 1",
                "ARRIVAL, 0, 3", "ARRIVAL, 30, 1", "ARRIVAL, 30, 3"})
        void isolinesShortlyAfterMidnight(TimeType timeType, int window, int daysToScan) {
            // from A at 00:20 or to B by 00:52: the trip of the day leaving at 00:31
            LocalDateTime time = DAY.atTime(0, timeType == TimeType.DEPARTURE ? 20 : 52);
            assertDepartsInEveryOffset(build(daysToScan, NIGHT_AND_EVENING), true, timeType, time, window,
                    DAY.atTime(0, 31));
        }

        @ParameterizedTest
        @EnumSource(TimeType.class)
        void tripBeforeMidnightOfTheDayDaylightSavingTimeStarts(TimeType timeType) {
            // GTFS counts the times of a service day from twelve hours before its noon, so Sunday 29 March 2026, when
            // daylight saving time starts, begins at 23:00 on Saturday: its trip leaving A at 00:10 leaves at 23:10 on
            // Saturday and reaches B at 23:30, which a query leaving from 23:05 or arriving by 23:32 finds
            LocalDate saturday = LocalDate.of(2026, 3, 28);
            LocalDateTime time = saturday.atTime(23, timeType == TimeType.DEPARTURE ? 5 : 32);
            assertDepartsInEveryOffset(build(3, 10), false, timeType, time, 0, saturday.atTime(23, 10));
        }

        @ParameterizedTest(name = "{0}, {1} days to scan")
        @CsvSource({"DEPARTURE, 1", "DEPARTURE, 2", "DEPARTURE, 3", "ARRIVAL, 1", "ARRIVAL, 2", "ARRIVAL, 3"})
        void connectionsOverTheNightDaylightSavingTimeStarts(TimeType timeType, int daysToScan) {
            assertWindowOverTheShortNight(false, timeType, daysToScan);
        }

        @ParameterizedTest(name = "{0}, {1} days to scan")
        @CsvSource({"DEPARTURE, 1", "DEPARTURE, 2", "DEPARTURE, 3", "ARRIVAL, 1", "ARRIVAL, 2", "ARRIVAL, 3"})
        void isolinesOverTheNightDaylightSavingTimeStarts(TimeType timeType, int daysToScan) {
            assertWindowOverTheShortNight(true, timeType, daysToScan);
        }

        /**
         * A route that runs on a few days only: the first and the last of them are as far as its trips go, also where
         * the next day (the day before, arriving) has no trips; and the day after the date of a query departing (before
         * it, arriving) is as far as it scans, whatever offset its time is written in.
         */
        @ParameterizedTest(name = "running from {0} to {1}, {2} at {3}")
        @CsvSource({"2026-08-17, 2026-08-18, DEPARTURE, 2026-08-17T00:20, 2026-08-17T00:31",
                "2026-08-17, 2026-08-18, ARRIVAL, 2026-08-17T00:52, 2026-08-17T00:31",
                "2026-08-17, 2026-08-18, DEPARTURE, 2026-08-18T23:20, 2026-08-18T23:31",
                "2026-08-17, 2026-08-18, ARRIVAL, 2026-08-19T00:52, 2026-08-18T23:31",
                "2026-08-19, 2026-08-19, DEPARTURE, 2026-08-18T00:20, 2026-08-19T00:31",
                "2026-08-16, 2026-08-16, ARRIVAL, 2026-08-17T23:52, 2026-08-16T23:31"})
        void tripsOfAFewDays(LocalDate first, LocalDate last, TimeType timeType, LocalDateTime time,
                             LocalDateTime departure) {
            assertDepartsInEveryOffset(build(3, first, last, NIGHT_AND_EVENING), false, timeType, time, 0, departure);
        }

        /**
         * Runs every trip on the days from a first to a last.
         */
        private static class ValidityMasker implements RaptorTripMaskProvider {

            private final LocalDate first;
            private final LocalDate last;
            private Map<String, String[]> tripIds = Map.of();

            ValidityMasker(LocalDate first, LocalDate last) {
                this.first = first;
                this.last = last;
            }

            @Override
            public void setTripIds(Map<String, String[]> routeTripIds) {
                tripIds = routeTripIds;
            }

            @Override
            public String getServiceIdForDate(LocalDate date) {
                return date.toString();
            }

            @Override
            public DayTripMask getDayTripMask(LocalDate date, QueryConfig queryConfig) {
                boolean runs = !date.isBefore(first) && !date.isAfter(last);
                Map<String, RouteTripMask> tripMasks = new HashMap<>();
                tripIds.forEach((routeId, trips) -> {
                    boolean[] tripMask = new boolean[trips.length];
                    Arrays.fill(tripMask, runs);
                    tripMasks.put(routeId, new RouteTripMask(tripMask));
                });

                return new DayTripMask(getServiceIdForDate(date), date, tripMasks);
            }
        }
    }

}
