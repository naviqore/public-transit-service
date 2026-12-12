package org.naviqore.app.dto;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.service.PublicTransitService;
import org.naviqore.service.PublicTransitServiceFactory;
import org.naviqore.service.RealtimeMode;
import org.naviqore.service.TimeType;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.timetable.realtime.RealtimeUpdate;
import org.naviqore.timetable.realtime.StopTimeUpdate;
import org.naviqore.timetable.realtime.TripUpdate;
import org.naviqore.timetable.type.ServiceDayTime;

import java.time.*;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DtoMapperTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Europe/Zurich");
    private static final LocalDate DAY = LocalDate.of(2026, Month.DECEMBER, 14);
    private static final ConnectionQueryConfig REALTIME = ConnectionQueryConfig.builder()
            .realtimeMode(RealtimeMode.REALTIME)
            .build();

    private PublicTransitService service;

    private static OffsetDateTime at(int hour, int minute) {
        return DAY.atTime(hour, minute).atZone(ZONE_ID).toOffsetDateTime();
    }

    private static ServiceDayTime time(String time) {
        return ServiceDayTime.parse(time);
    }

    private static StopTimeUpdate expected(String time, boolean skipped) {
        return new StopTimeUpdate(time(time), time(time), skipped);
    }

    /**
     * Builds the service with a trip through the given stops of A, B and C, at the given times, and its update.
     */
    private static PublicTransitService service(List<String> stops, List<String> times,
                                                TripUpdate update) throws Exception {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), DAY.minusDays(7), DAY.plusDays(7));
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        builder.addStop("C", "C", 47.2, 8.0);
        builder.addRoute("route", "agency", "1", "A - C", RouteType.parse(3));
        builder.addTrip("trip", "route", "daily", "C");
        for (int i = 0; i < stops.size(); i++) {
            builder.addStopTime("trip", stops.get(i), time(times.get(i)), time(times.get(i)));
        }
        GtfsSchedule schedule = builder.build();

        Instant timestamp = DAY.atTime(9, 0).atZone(ZONE_ID).toInstant();
        return new PublicTransitServiceFactory(ServiceConfig.builder()
                .timetableRepository(() -> schedule)
                .realtimeRepository(_ -> new RealtimeUpdate(timestamp, List.of(update)))
                .build()).create().withRealtime();
    }

    /**
     * A trip at A twice at the same time, with B between, which skips its first call at A.
     */
    private static PublicTransitService setUpLoop() throws Exception {
        return service(List.of("A", "B", "A", "C"), List.of("10:00:00", "10:00:00", "10:00:00", "10:10:00"),
                new TripUpdate("trip", DAY, false,
                        List.of(expected("10:00:00", true), expected("10:00:00", false), expected("10:00:00", false),
                                expected("10:10:00", false))));
    }

    @BeforeEach
    void setUp() throws Exception {
        // a trip from A over B to C that skips B
        service = service(List.of("A", "B", "C"), List.of("10:00:00", "10:10:00", "10:20:00"),
                new TripUpdate("trip", DAY, false,
                        List.of(expected("10:05:00", false), expected("10:15:00", true), expected("10:25:00", false))));
    }

    @Test
    void connectingLegOfADepartureIsoline_startsAtTheLastStopBeforeThatTheTripDoesNotSkip() throws Exception {
        Map<org.naviqore.service.Stop, org.naviqore.service.Connection> isolines = service.getIsolines(
                service.getStopById("A"), at(10, 0), TimeType.DEPARTURE, REALTIME);
        org.naviqore.service.Stop stop = service.getStopById("C");

        Leg leg = DtoMapper.map(stop, isolines.get(stop), TimeType.DEPARTURE, false).getConnectingLeg();

        assertThat(leg.getFromStop()).extracting(Stop::getId).isEqualTo("A");
        assertThat(leg.getDepartureTime()).isEqualTo(at(10, 0));
        assertThat(leg.getExpectedDepartureTime()).isEqualTo(at(10, 5));
    }

    @Test
    void connectingLegOfAnArrivalIsoline_endsAtTheFirstStopAfterThatTheTripDoesNotSkip() throws Exception {
        Map<org.naviqore.service.Stop, org.naviqore.service.Connection> isolines = service.getIsolines(
                service.getStopById("C"), at(10, 30), TimeType.ARRIVAL, REALTIME);
        org.naviqore.service.Stop stop = service.getStopById("A");

        Leg leg = DtoMapper.map(stop, isolines.get(stop), TimeType.ARRIVAL, false).getConnectingLeg();

        assertThat(leg.getToStop()).extracting(Stop::getId).isEqualTo("C");
        assertThat(leg.getArrivalTime()).isEqualTo(at(10, 20));
        assertThat(leg.getExpectedArrivalTime()).isEqualTo(at(10, 25));
    }

    @Test
    void connectingLegOfADepartureIsoline_startsBeforeItsCall_ofATripAtTheStopTwiceAtTheSameTime() throws Exception {
        service = setUpLoop();
        Map<org.naviqore.service.Stop, org.naviqore.service.Connection> isolines = service.getIsolines(
                service.getStopById("B"), at(10, 0), TimeType.DEPARTURE, REALTIME);
        org.naviqore.service.Stop stop = service.getStopById("A");

        Leg leg = DtoMapper.map(stop, isolines.get(stop), TimeType.DEPARTURE, false).getConnectingLeg();

        assertThat(leg.getFromStop()).extracting(Stop::getId).isEqualTo("B");
        assertThat(leg.getToStop()).extracting(Stop::getId).isEqualTo("A");
    }

    @Test
    void connectingLegOfAnArrivalIsoline_endsAfterItsCall_ofATripAtTheStopTwiceAtTheSameTime() throws Exception {
        service = setUpLoop();
        Map<org.naviqore.service.Stop, org.naviqore.service.Connection> isolines = service.getIsolines(
                service.getStopById("C"), at(10, 10), TimeType.ARRIVAL, REALTIME);
        org.naviqore.service.Stop stop = service.getStopById("A");

        Leg leg = DtoMapper.map(stop, isolines.get(stop), TimeType.ARRIVAL, false).getConnectingLeg();

        assertThat(leg.getFromStop()).extracting(Stop::getId).isEqualTo("A");
        assertThat(leg.getToStop()).extracting(Stop::getId).isEqualTo("C");
        assertThat(leg.getArrivalTime()).isEqualTo(at(10, 10));
    }
}
