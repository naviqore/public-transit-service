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

    @BeforeEach
    void setUp() throws Exception {
        // a trip from A over B to C that skips B
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), DAY.minusDays(7), DAY.plusDays(7));
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        builder.addStop("C", "C", 47.2, 8.0);
        builder.addRoute("route", "agency", "1", "A - C", RouteType.parse(3));
        builder.addTrip("trip", "route", "daily", "C");
        builder.addStopTime("trip", "A", time("10:00:00"), time("10:00:00"));
        builder.addStopTime("trip", "B", time("10:10:00"), time("10:10:00"));
        builder.addStopTime("trip", "C", time("10:20:00"), time("10:20:00"));
        GtfsSchedule schedule = builder.build();

        TripUpdate update = new TripUpdate("trip", DAY, false,
                List.of(new StopTimeUpdate(time("10:05:00"), time("10:05:00"), false),
                        new StopTimeUpdate(time("10:15:00"), time("10:15:00"), true),
                        new StopTimeUpdate(time("10:25:00"), time("10:25:00"), false)));
        Instant timestamp = DAY.atTime(9, 0).atZone(ZONE_ID).toInstant();
        service = new PublicTransitServiceFactory(ServiceConfig.builder()
                .timetableRepository(() -> schedule)
                .realtimeRepository(_ -> new RealtimeUpdate(timestamp, List.of(update)))
                .build()).create().withRealtime();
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
}
