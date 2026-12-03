package org.naviqore.gtfs.schedule.model;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.timetable.model.StopTimeOnServiceDay;
import org.naviqore.timetable.type.ServiceDayTime;
import org.naviqore.timetable.type.TimeType;

import java.time.*;
import java.util.EnumSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The stop times of a stop over a time window that ends after midnight, in whatever offset it is written: the same
 * window finds the same stop times on the same service days, those of the next service day included.
 */
class GtfsScheduleStopTimesTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Europe/Zurich");
    private static final LocalDate MONDAY = LocalDate.of(2026, Month.DECEMBER, 14);
    private static final LocalDate TUESDAY = MONDAY.plusDays(1);
    // daylight saving time starts on Sunday, 29 March 2026: the times of that day count from 23:00 on Saturday
    private static final LocalDate SATURDAY_BEFORE_DST = LocalDate.of(2026, Month.MARCH, 28);

    private GtfsSchedule schedule;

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
    void setUp() {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), LocalDate.of(2026, Month.JANUARY, 1),
                LocalDate.of(2026, Month.DECEMBER, 31));
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        builder.addRoute("route", "agency", "1", "A - B", RouteType.parse(3));
        // from A at 23:50, at 00:10 and at 00:30 of the next day, written past midnight of its service day
        addTrip(builder, "evening", "23:50:00");
        addTrip(builder, "early", "00:10:00");
        addTrip(builder, "late", "24:30:00");
        schedule = builder.build();
    }

    /**
     * The trips leaving A in a window written in the given offset, on their service days.
     */
    private List<Departure> departures(OffsetDateTime from, OffsetDateTime to, String offset) {
        ZoneOffset zoneOffset = ZoneOffset.of(offset);
        List<StopTimeOnServiceDay<StopTime>> stopTimes = schedule.getStopTimes("A",
                from.withOffsetSameInstant(zoneOffset), to.withOffsetSameInstant(zoneOffset), TimeType.DEPARTURE);

        return stopTimes.stream()
                .map(stopTime -> new Departure(stopTime.stopTime().trip().getId(), stopTime.serviceDay()))
                .toList();
    }

    @ParameterizedTest
    @ValueSource(strings = {"+01:00", "Z", "+03:00"})
    void windowEndingAfterMidnight_findsTheStopTimesOfTheNextServiceDay(String offset) {
        // in UTC, the window ends at 23:45 on Monday
        List<Departure> departures = departures(at(MONDAY, 23, 0), at(TUESDAY, 0, 45), offset);

        assertThat(departures).containsExactly(new Departure("evening", MONDAY), new Departure("early", TUESDAY),
                new Departure("late", MONDAY));
    }

    @ParameterizedTest
    @ValueSource(strings = {"+01:00", "Z", "+03:00"})
    void eveningBeforeDaylightSavingTime_findsTheStopTimesOfTheNextServiceDay(String offset) {
        // the trip at 00:10 on Sunday leaves at 23:10 on Saturday
        List<Departure> departures = departures(at(SATURDAY_BEFORE_DST, 23, 0), at(SATURDAY_BEFORE_DST, 23, 30),
                offset);

        assertThat(departures).containsExactly(new Departure("early", SATURDAY_BEFORE_DST.plusDays(1)));
    }

    private record Departure(String trip, LocalDate serviceDay) {
    }
}
