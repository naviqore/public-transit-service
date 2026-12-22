package org.naviqore.service.raptor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.service.*;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.service.exception.StopNotFoundException;
import org.naviqore.timetable.type.ServiceDayTime;

import java.io.IOException;
import java.time.*;
import java.util.EnumSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The stop times of a stop around midnight: each is dated by the service day it runs on, and the same window gives the
 * same stop times in whatever offset it is written.
 */
class StopTimesTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Europe/Zurich");
    private static final LocalDate MONDAY = LocalDate.of(2026, Month.DECEMBER, 14);
    private static final LocalDate TUESDAY = MONDAY.plusDays(1);

    private PublicTransitService service;
    private Stop stop;

    private static OffsetDateTime at(LocalDate date, int hour, int minute) {
        return date.atTime(hour, minute).atZone(ZONE_ID).toOffsetDateTime();
    }

    private static void addTrip(GtfsScheduleBuilder builder, String id, String departure) {
        ServiceDayTime time = ServiceDayTime.parse(departure);
        ServiceDayTime arrival = new ServiceDayTime(time.getTotalSeconds() + 600);
        builder.addTrip(id, "route", "daily", "B");
        builder.addStopTime(id, "A", time, time);
        builder.addStopTime(id, "B", arrival, arrival);
    }

    @BeforeEach
    void setUp() throws IOException, InterruptedException, StopNotFoundException {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), MONDAY.minusDays(7), MONDAY.plusDays(7));
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        builder.addRoute("route", "agency", "1", "A - B", RouteType.parse(3));
        // from A at 23:50, at 00:10 and at 00:30 of the next day, written past midnight of its service day
        addTrip(builder, "evening", "23:50:00");
        addTrip(builder, "early", "00:10:00");
        addTrip(builder, "late", "24:30:00");
        GtfsSchedule schedule = builder.build();

        service = new PublicTransitServiceFactory(
                ServiceConfig.builder().timetableRepository(() -> schedule).build()).create();
        stop = service.getStopById("A");
    }

    /**
     * The departures from A in a window, written in the given offset.
     */
    private List<OffsetDateTime> departures(OffsetDateTime from, OffsetDateTime to, String offset) {
        ZoneOffset zoneOffset = ZoneOffset.of(offset);
        List<StopTime> stopTimes = service.getStopTimes(stop, from.withOffsetSameInstant(zoneOffset),
                to.withOffsetSameInstant(zoneOffset), TimeType.DEPARTURE, StopScope.STRICT, RealtimeMode.REALTIME);

        return stopTimes.stream().map(StopTime::getDepartureTime).toList();
    }

    @ParameterizedTest
    @ValueSource(strings = {"+01:00", "Z", "+03:00"})
    void windowAcrossMidnight_datesTheStopTimesOfTheNextServiceDayByIt(String offset) {
        // in UTC, the window ends at 23:45 on Monday
        List<OffsetDateTime> departures = departures(at(MONDAY, 23, 0), at(TUESDAY, 0, 45), offset);

        assertThat(departures).containsExactly(at(MONDAY, 23, 50), at(TUESDAY, 0, 10), at(TUESDAY, 0, 30));
    }

    @ParameterizedTest
    @ValueSource(strings = {"+01:00", "Z", "+03:00"})
    void windowAfterMidnight_datesTheStopTimesOfTheServiceDayBeforeByIt(String offset) {
        // in UTC, the window is from 23:00 to 23:45 on Monday
        List<OffsetDateTime> departures = departures(at(TUESDAY, 0, 0), at(TUESDAY, 0, 45), offset);

        assertThat(departures).containsExactly(at(TUESDAY, 0, 10), at(TUESDAY, 0, 30));
    }
}
