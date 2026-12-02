package org.naviqore.service.raptor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.service.Connection;
import org.naviqore.service.PublicTransitService;
import org.naviqore.service.PublicTransitServiceFactory;
import org.naviqore.service.TimeType;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.service.exception.ConnectionRoutingException;
import org.naviqore.service.exception.StopNotFoundException;
import org.naviqore.timetable.type.ServiceDayTime;

import java.io.IOException;
import java.time.*;
import java.util.EnumSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The maximum travel duration of a query at a time: a connection that takes longer does not hide one within the limit
 * that leaves later (arrives earlier, for an arrival query), which the service searches again for.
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
        List<String> stops = List.of("A", "B", "C", "D", "E");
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
