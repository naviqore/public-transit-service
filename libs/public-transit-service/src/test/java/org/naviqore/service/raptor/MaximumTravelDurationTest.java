package org.naviqore.service.raptor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.service.*;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.service.exception.ConnectionRoutingException;
import org.naviqore.service.exception.StopNotFoundException;
import org.naviqore.timetable.type.ServiceDayTime;

import java.io.IOException;
import java.time.*;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The maximum travel duration of a query at a time: a connection that takes longer does not hide one within the limit
 * that leaves later (arrives earlier, for an arrival query), which the service searches on for, up to two hours after
 * the time of the query (before it). For every connection within the limit that leaves in those two hours, the query
 * reports it or one that beats it. An isoline at a time keeps the earliest arrival at a stop only if it is within the
 * limit; over a time window, it finds the shorter connection.
 */
class MaximumTravelDurationTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Europe/Zurich");
    private static final LocalDate MONDAY = LocalDate.of(2026, Month.JANUARY, 12);

    private PublicTransitService service;

    private static OffsetDateTime at(int hour, int minute) {
        return MONDAY.atTime(hour, minute).atZone(ZONE_ID).toOffsetDateTime();
    }

    private static ConnectionQueryConfig within(int minutes) {
        return ConnectionQueryConfig.builder().maximumTravelDuration(minutes * 60).build();
    }

    /**
     * Adds a trip of a route of its own, calling at stops at times of the day.
     */
    private static void addTrip(GtfsScheduleBuilder builder, String trip, String... stopsAndTimes) {
        builder.addRoute(trip, "agency", trip, trip, RouteType.parse(3));
        builder.addTrip(trip, trip, "daily", trip);
        for (int i = 0; i < stopsAndTimes.length; i += 2) {
            ServiceDayTime time = ServiceDayTime.parse(stopsAndTimes[i + 1] + ":00");
            builder.addStopTime(trip, stopsAndTimes[i], time, time);
        }
    }

    @BeforeEach
    void setUp() throws IOException, InterruptedException {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), MONDAY.minusDays(14), MONDAY.plusDays(21));
        // too far apart to walk
        List<String> stops = List.of("A", "B", "C", "D", "E", "F", "G", "H", "I", "L", "M", "N", "O", "P", "Q");
        for (int i = 0; i < stops.size(); i++) {
            builder.addStop(stops.get(i), stops.get(i), 47.0 + i / 10.0, 8.0);
        }
        // from A to B in 16 minutes at 06:00 and 06:24, in 11 minutes at 06:06 and 06:23
        addTrip(builder, "slow-1", "A", "06:00", "B", "06:16");
        addTrip(builder, "fast-1", "A", "06:06", "B", "06:17");
        addTrip(builder, "fast-2", "A", "06:23", "B", "06:34");
        addTrip(builder, "slow-2", "A", "06:24", "B", "06:40");
        // from C to D in 40 minutes at 07:00 and in 25 minutes at 07:20, and by a change at E at 07:12 in 18 minutes
        addTrip(builder, "direct-slow", "C", "07:00", "D", "07:40");
        addTrip(builder, "direct-fast", "C", "07:20", "D", "07:45");
        addTrip(builder, "to-e", "C", "07:12", "E", "07:15");
        addTrip(builder, "from-e", "E", "07:20", "D", "07:30");
        // from F to G in 8 minutes at 07:00 and at 09:00, and in 12 minutes every two minutes in between
        addTrip(builder, "early", "F", "07:00", "G", "07:08");
        for (LocalTime time = LocalTime.of(7, 10); time.isBefore(LocalTime.of(9, 0)); time = time.plusMinutes(2)) {
            addTrip(builder, "slow-" + time, "F", time.toString(), "G", time.plusMinutes(12).toString());
        }
        addTrip(builder, "late", "F", "09:00", "G", "09:08");
        // from H to I in 10 minutes at 08:00 and at 12:30, and in 25 minutes every hour in between
        addTrip(builder, "before", "H", "08:00", "I", "08:10");
        for (int hour = 8; hour <= 11; hour++) {
            addTrip(builder, "hourly-" + hour, "H", LocalTime.of(hour, 40).toString(), "I",
                    LocalTime.of(hour + 1, 5).toString());
        }
        addTrip(builder, "after", "H", "12:30", "I", "12:40");
        // from L to M in 45 minutes at 11:30, and in 13 minutes at 12:05
        addTrip(builder, "long", "L", "11:30", "M", "12:15");
        addTrip(builder, "short", "L", "12:05", "M", "12:18");
        // from N to O in 65 minutes at 08:00, in 55 at 09:45 and in 30 at 10:05, and then in 65 minutes at 10:55
        addTrip(builder, "first", "N", "08:00", "O", "09:05");
        addTrip(builder, "second", "N", "09:45", "O", "10:40");
        addTrip(builder, "third", "N", "10:05", "O", "10:35");
        addTrip(builder, "last", "N", "10:55", "O", "12:00");
        // from P to Q in 12 minutes every two minutes from 07:10, in 10 minutes at 09:05 and in 2 minutes at 09:12
        for (LocalTime time = LocalTime.of(7, 10); time.isBefore(LocalTime.of(9, 20)); time = time.plusMinutes(2)) {
            addTrip(builder, "many-" + time, "P", time.toString(), "Q", time.plusMinutes(12).toString());
        }
        addTrip(builder, "in-time", "P", "09:05", "Q", "09:15");
        addTrip(builder, "beyond", "P", "09:12", "Q", "09:14");
        // from J to K in 2 minutes at 08:00, or on foot in about 4 minutes
        builder.addStop("J", "J", 48.5, 8.0);
        builder.addStop("K", "K", 48.503, 8.0);
        addTrip(builder, "ride", "J", "08:00", "K", "08:02");
        GtfsSchedule schedule = builder.build();

        service = new PublicTransitServiceFactory(
                ServiceConfig.builder().timetableRepository(() -> schedule).build()).create();
    }

    private List<Connection> connections(String from, String to, OffsetDateTime time, TimeType timeType,
                                         ConnectionQueryConfig config) throws ConnectionRoutingException, StopNotFoundException {
        return service.getConnections(service.getStopById(from), service.getStopById(to), time, timeType, config);
    }

    @Test
    void aConnectionThatTakesTooLong_doesNotHideAShorterOneLeavingLater() throws ConnectionRoutingException, StopNotFoundException {
        // from 06:00, the trip of 16 minutes arrives first, at 06:16; within 15 minutes, only the trip of 06:06 does
        List<Connection> unlimited = connections("A", "B", at(6, 0), TimeType.DEPARTURE,
                ConnectionQueryConfig.builder().build());
        assertThat(unlimited).hasSize(1);
        assertThat(unlimited.getFirst().getArrivalTime()).isEqualTo(at(6, 16));

        List<Connection> connections = connections("A", "B", at(6, 0), TimeType.DEPARTURE, within(15));
        assertThat(connections).hasSize(1);
        assertThat(connections.getFirst().getDepartureTime()).isEqualTo(at(6, 6));
        assertThat(connections.getFirst().getArrivalTime()).isEqualTo(at(6, 17));
    }

    @Test
    void aConnectionThatTakesTooLong_doesNotHideAShorterOneArrivingEarlier_routingBackward() throws ConnectionRoutingException, StopNotFoundException {
        // by 06:40, the trip of 16 minutes leaves last, at 06:24; within 15 minutes, only the trip of 06:23 does
        List<Connection> unlimited = connections("A", "B", at(6, 40), TimeType.ARRIVAL,
                ConnectionQueryConfig.builder().build());
        assertThat(unlimited).hasSize(1);
        assertThat(unlimited.getFirst().getDepartureTime()).isEqualTo(at(6, 24));

        List<Connection> connections = connections("A", "B", at(6, 40), TimeType.ARRIVAL, within(15));
        assertThat(connections).hasSize(1);
        assertThat(connections.getFirst().getDepartureTime()).isEqualTo(at(6, 23));
        assertThat(connections.getFirst().getArrivalTime()).isEqualTo(at(6, 34));
    }

    @Test
    void aConnectionWithinTheLimit_isKeptOnceBesideAShorterOneOfALaterSearch() throws ConnectionRoutingException, StopNotFoundException {
        // from 07:00 within 30 minutes: the change at E is within the limit, the direct trip of 07:00 is not, and the
        // search again from 07:10 finds the change again and the direct trip of 07:20
        List<Connection> connections = connections("C", "D", at(7, 0), TimeType.DEPARTURE, within(30));

        assertThat(connections).hasSize(2);
        assertThat(connections).extracting(Connection::getDepartureTime).containsExactly(at(7, 12), at(7, 20));
        assertThat(connections).extracting(Connection::getArrivalTime).containsExactly(at(7, 30), at(7, 45));
        assertThat(connections).extracting(connection -> connection.getLegs().size()).containsExactly(2, 1);
    }

    @Test
    void noConnectionWithinTheLimit_isNone() throws ConnectionRoutingException, StopNotFoundException {
        // no trip from A to B takes ten minutes or less, on any day
        assertThat(connections("A", "B", at(6, 0), TimeType.DEPARTURE, within(10))).isEmpty();
        assertThat(connections("A", "B", at(6, 40), TimeType.ARRIVAL, within(10))).isEmpty();
    }

    @Test
    void aShorterConnection_isFoundAfterManyThatTakeTooLong() throws ConnectionRoutingException, StopNotFoundException {
        // from 07:10, a trip of 12 minutes leaves every two minutes, each before one within 10 minutes could after the
        // one before it: only the trip of 09:00 takes 8 minutes
        List<Connection> connections = connections("F", "G", at(7, 10), TimeType.DEPARTURE, within(10));

        assertThat(connections).hasSize(1);
        assertThat(connections.getFirst().getDepartureTime()).isEqualTo(at(9, 0));
        assertThat(connections.getFirst().getArrivalTime()).isEqualTo(at(9, 8));
    }

    @Test
    void aShorterConnection_isFoundBeforeManyThatTakeTooLong_routingBackward() throws ConnectionRoutingException, StopNotFoundException {
        // by 09:05, a trip of 12 minutes arrives every two minutes back to 07:22: only the trip of 07:00 takes 8
        // minutes
        List<Connection> connections = connections("F", "G", at(9, 5), TimeType.ARRIVAL, within(10));

        assertThat(connections).hasSize(1);
        assertThat(connections.getFirst().getDepartureTime()).isEqualTo(at(7, 0));
        assertThat(connections.getFirst().getArrivalTime()).isEqualTo(at(7, 8));
    }

    @Test
    void aWalkThatTakesTooLong_doesNotHideARideWithinTheLimit() throws ConnectionRoutingException, StopNotFoundException {
        // from 07:30, the walk arrives before the trip of 08:00, with no ride
        List<Connection> unlimited = connections("J", "K", at(7, 30), TimeType.DEPARTURE,
                ConnectionQueryConfig.builder().build());
        assertThat(unlimited).hasSize(1);
        Connection walk = unlimited.getFirst();
        assertThat(walk.getLegs()).noneMatch(leg -> leg.getLegType() == LegType.PUBLIC_TRANSIT);
        assertThat(Duration.between(walk.getDepartureTime(), walk.getArrivalTime())).isGreaterThan(
                Duration.ofMinutes(3));

        List<Connection> connections = connections("J", "K", at(7, 30), TimeType.DEPARTURE, within(3));
        assertThat(connections).hasSize(1);
        assertThat(connections.getFirst().getDepartureTime()).isEqualTo(at(8, 0));
        assertThat(connections.getFirst().getArrivalTime()).isEqualTo(at(8, 2));
    }

    @Test
    void aFractionOfASecondInTheTimeOfTheQuery_doesNotEndTheSearch() throws ConnectionRoutingException, StopNotFoundException {
        // the trip of 06:00 takes a second too long, so the search goes on a second after it leaves: counted from the
        // whole second of the time of the query, which the router searches from
        ConnectionQueryConfig config = ConnectionQueryConfig.builder().maximumTravelDuration(16 * 60 - 1).build();
        for (int nanos : new int[]{0, 500_000_000, 999_999_999}) {
            List<Connection> connections = connections("A", "B", at(5, 59).plusNanos(nanos), TimeType.DEPARTURE,
                    config);

            assertThat(connections).extracting(Connection::getDepartureTime).containsExactly(at(6, 6));
        }
    }

    @Test
    void aFractionOfASecondInTheTimeOfTheQuery_doesNotEndTheSearch_routingBackward() throws ConnectionRoutingException, StopNotFoundException {
        // the trip of 06:24 takes a second too long, so the search goes on a second before it arrives
        ConnectionQueryConfig config = ConnectionQueryConfig.builder().maximumTravelDuration(16 * 60 - 1).build();
        for (int nanos : new int[]{0, 500_000_000, 999_999_999}) {
            List<Connection> connections = connections("A", "B", at(6, 41).plusNanos(nanos), TimeType.ARRIVAL, config);

            assertThat(connections).extracting(Connection::getDepartureTime).containsExactly(at(6, 23));
        }
    }

    @Test
    void theSearchGoesOn_upToTwoHoursAfterTheTimeOfTheQuery() throws ConnectionRoutingException, StopNotFoundException {
        // the trip of 45 minutes arrives at 12:15, so one within 15 minutes leaves from 12:00 on: two hours after
        // 10:00, from where the search finds the trip of 12:05, and more than two after 09:59
        List<Connection> connections = connections("L", "M", at(10, 0), TimeType.DEPARTURE, within(15));

        assertThat(connections).extracting(Connection::getDepartureTime).containsExactly(at(12, 5));
        assertThat(connections("L", "M", at(9, 59), TimeType.DEPARTURE, within(15))).isEmpty();
    }

    @Test
    void noConnectionWithinTheLimitInTheTwoHours_isNone_whileATimeWindowFindsALaterOne() throws ConnectionRoutingException, StopNotFoundException {
        // from 09:30, the trips of the next two hours take 25 minutes; the trip of 10 minutes leaves at 12:30
        ConnectionQueryConfig overFourHours = within(15).toBuilder().timeWindowDuration(4 * 60 * 60).build();

        assertThat(connections("H", "I", at(9, 30), TimeType.DEPARTURE, within(15))).isEmpty();
        assertThat(connections("H", "I", at(9, 30), TimeType.DEPARTURE, overFourHours)).extracting(
                Connection::getDepartureTime).containsExactly(at(12, 30));
    }

    @Test
    void noConnectionWithinTheLimitInTheTwoHours_isNone_whileATimeWindowFindsAnEarlierOne_routingBackward() throws ConnectionRoutingException, StopNotFoundException {
        // by 11:10, the trips of the two hours before take 25 minutes; the trip of 10 minutes arrives at 08:10
        ConnectionQueryConfig overFourHours = within(15).toBuilder().timeWindowDuration(4 * 60 * 60).build();

        assertThat(connections("H", "I", at(11, 10), TimeType.ARRIVAL, within(15))).isEmpty();
        assertThat(connections("H", "I", at(11, 10), TimeType.ARRIVAL, overFourHours)).extracting(
                Connection::getArrivalTime).containsExactly(at(8, 10));
    }

    @Test
    void aConnectionLeavingAfterTheTwoHours_isReportedWhereItBeatsOneLeavingInThem() throws ConnectionRoutingException, StopNotFoundException {
        // from 08:00 within an hour: the trip of 09:45 leaves in the two hours, and the trip of 10:05 after them
        // arrives before it, so that a search finds it instead
        List<Connection> connections = connections("N", "O", at(8, 0), TimeType.DEPARTURE, within(60));

        assertThat(connections).hasSize(1);
        assertThat(connections.getFirst().getDepartureTime()).isEqualTo(at(10, 5));
        assertThat(connections.getFirst().getArrivalTime()).isEqualTo(at(10, 35));
    }

    @Test
    void aConnectionArrivingBeforeTheTwoHours_isReportedWhereItBeatsOneArrivingInThem_routingBackward() throws ConnectionRoutingException, StopNotFoundException {
        // by 12:38 within an hour: the trip arriving at 10:40 arrives in the two hours, and the trip arriving at 10:35
        // before them leaves after it
        List<Connection> connections = connections("N", "O", at(12, 38), TimeType.ARRIVAL, within(60));

        assertThat(connections).hasSize(1);
        assertThat(connections.getFirst().getDepartureTime()).isEqualTo(at(10, 5));
        assertThat(connections.getFirst().getArrivalTime()).isEqualTo(at(10, 35));
    }

    @Test
    void aConnectionLeavingAfterTheTwoHours_isReportedAfterTheTimeWindowsToo() throws ConnectionRoutingException, StopNotFoundException {
        // from 07:10 within 10 minutes, the trips of 12 minutes take more searches than are made at a time, so the rest
        // of the two hours is searched as time windows: they leave out the trip of 09:05, which the trip of 09:12
        // beats, and that one leaves two minutes after them
        List<Connection> connections = connections("P", "Q", at(7, 10), TimeType.DEPARTURE, within(10));

        assertThat(connections).hasSize(1);
        assertThat(connections.getFirst().getDepartureTime()).isEqualTo(at(9, 12));
        assertThat(connections.getFirst().getArrivalTime()).isEqualTo(at(9, 14));
    }

    @Test
    void aLimitOfNoTimeAtAll_findsNoConnection() throws ConnectionRoutingException, StopNotFoundException {
        ConnectionQueryConfig atATime = ConnectionQueryConfig.builder().maximumTravelDuration(0).build();
        ConnectionQueryConfig overATimeWindow = atATime.toBuilder().timeWindowDuration(30 * 60).build();

        assertThat(connections("A", "B", at(6, 0), TimeType.DEPARTURE, atATime)).isEmpty();
        assertThat(connections("A", "B", at(6, 0), TimeType.DEPARTURE, overATimeWindow)).isEmpty();
        assertThat(
                service.getIsolines(service.getStopById("A"), at(6, 0), TimeType.DEPARTURE, overATimeWindow)).isEmpty();
    }

    @Test
    void aTimeWindow_reportsEveryConnectionWithinTheLimitInIt() throws ConnectionRoutingException, StopNotFoundException {
        // of the four trips leaving in the half hour from 06:00, the two of 11 minutes
        ConnectionQueryConfig config = ConnectionQueryConfig.builder()
                .timeWindowDuration(30 * 60)
                .maximumTravelDuration(15 * 60)
                .build();

        List<Connection> connections = connections("A", "B", at(6, 0), TimeType.DEPARTURE, config);
        assertThat(connections).extracting(Connection::getDepartureTime).containsExactly(at(6, 6), at(6, 23));
        assertThat(connections).extracting(Connection::getArrivalTime).containsExactly(at(6, 17), at(6, 34));
    }

    @Test
    void anIsoline_keepsTheEarliestArrivalAtAStopOnlyIfWithinTheLimit() throws ConnectionRoutingException, StopNotFoundException {
        // the earliest arrival at B takes 16 minutes: an isoline at a time does not search on for the trip of 11
        // minutes, which leaves later
        Map<Stop, Connection> isolines = service.getIsolines(service.getStopById("A"), at(6, 0), TimeType.DEPARTURE,
                within(15));

        assertThat(isolines).doesNotContainKey(service.getStopById("B"));
    }

    @Test
    void anIsolineOverATimeWindow_findsTheShorterConnectionInIt() throws ConnectionRoutingException, StopNotFoundException {
        ConnectionQueryConfig config = ConnectionQueryConfig.builder()
                .timeWindowDuration(10 * 60)
                .maximumTravelDuration(15 * 60)
                .build();

        Map<Stop, Connection> isolines = service.getIsolines(service.getStopById("A"), at(6, 0), TimeType.DEPARTURE,
                config);

        Connection connection = isolines.get(service.getStopById("B"));
        assertThat(connection).isNotNull();
        assertThat(connection.getDepartureTime()).isEqualTo(at(6, 6));
        assertThat(connection.getArrivalTime()).isEqualTo(at(6, 17));
    }

    @Test
    void aTimeWindow_findsTheShorterConnectionInIt() throws ConnectionRoutingException, StopNotFoundException {
        // the range query of a time window finds every departure in it, of which the limit keeps the shorter one
        ConnectionQueryConfig config = ConnectionQueryConfig.builder()
                .timeWindowDuration(10 * 60)
                .maximumTravelDuration(15 * 60)
                .build();

        List<Connection> connections = connections("A", "B", at(6, 0), TimeType.DEPARTURE, config);
        assertThat(connections).hasSize(1);
        assertThat(connections.getFirst().getDepartureTime()).isEqualTo(at(6, 6));
    }
}
