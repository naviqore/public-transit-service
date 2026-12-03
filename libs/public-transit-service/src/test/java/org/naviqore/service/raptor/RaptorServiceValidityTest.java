package org.naviqore.service.raptor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.service.Validity;
import org.naviqore.timetable.type.ServiceDayTime;

import java.time.*;
import java.util.EnumSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A time lies within the validity of the schedule if the date it falls on in the time zone of the routes with trips
 * does, so that the same instant is within it or not in whatever offset it is written; with routes in several time
 * zones, and by default, it is the date in its offset.
 */
class RaptorServiceValidityTest {

    private static final ZoneId ZURICH = ZoneId.of("Europe/Zurich");
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final LocalDate FIRST_DAY = LocalDate.of(2026, Month.DECEMBER, 14);
    private static final LocalDate LAST_DAY = LocalDate.of(2026, Month.DECEMBER, 20);

    /**
     * A time in Zurich, written in the given offset.
     */
    private static OffsetDateTime at(LocalDate date, int hour, int minute, String offset) {
        return date.atTime(hour, minute).atZone(ZURICH).withZoneSameInstant(ZoneOffset.of(offset)).toOffsetDateTime();
    }

    /**
     * A schedule from the first to the last day, with a route with a trip of an agency in each of the time zones.
     */
    private static GtfsScheduleBuilder builder(ZoneId... zones) {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), FIRST_DAY, LAST_DAY);
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        for (ZoneId zone : zones) {
            String id = zone.getId();
            builder.addAgency(id, id, "", zone);
            builder.addRoute(id, id, "1", "A - B", RouteType.parse(3));
            builder.addTrip(id, id, "daily", "B");
            builder.addStopTime(id, "A", ServiceDayTime.parse("08:00:00"), ServiceDayTime.parse("08:00:00"));
            builder.addStopTime(id, "B", ServiceDayTime.parse("08:10:00"), ServiceDayTime.parse("08:10:00"));
        }

        return builder;
    }

    @ParameterizedTest
    @ValueSource(strings = {"Z", "+03:00"})
    void routesInOneTimeZone_timeIsWithinByItsDateInIt(String offset) {
        Validity validity = new RaptorServiceValidity(builder(ZURICH).build());

        // 00:30 on the first day is on the day before in UTC, 23:30 on the last day on the day after in +03:00
        assertThat(validity.isWithin(at(FIRST_DAY, 0, 30, offset))).isTrue();
        assertThat(validity.isWithin(at(LAST_DAY, 23, 30, offset))).isTrue();
        assertThat(validity.isWithin(at(FIRST_DAY.minusDays(1), 23, 30, offset))).isFalse();
        assertThat(validity.isWithin(at(LAST_DAY.plusDays(1), 0, 30, offset))).isFalse();
    }

    @Test
    void routesInTwoTimeZones_timeIsWithinByItsDateInItsOffset() {
        Validity validity = new RaptorServiceValidity(builder(ZURICH, NEW_YORK).build());

        assertThat(validity.isWithin(at(FIRST_DAY, 0, 30, "+01:00"))).isTrue();
        assertThat(validity.isWithin(at(FIRST_DAY, 0, 30, "Z"))).isFalse();
    }

    @Test
    void routeWithoutTripsInAnotherTimeZone_isNotCounted() {
        // the router, built from the trips, knows only the routes in Zurich and dates a query there
        GtfsScheduleBuilder builder = builder(ZURICH);
        builder.addAgency("UTC", "UTC", "", ZoneOffset.UTC);
        builder.addRoute("UTC", "UTC", "1", "A - B", RouteType.parse(3));
        Validity validity = new RaptorServiceValidity(builder.build());

        assertThat(validity.isWithin(at(FIRST_DAY, 0, 30, "+01:00"))).isTrue();
        assertThat(validity.isWithin(at(FIRST_DAY, 0, 30, "Z"))).isTrue();
    }

    @Test
    void byDefault_timeIsWithinByItsDateInItsOffset() {
        Validity validity = new Dates(FIRST_DAY, LAST_DAY);

        assertThat(validity.isWithin(at(FIRST_DAY, 0, 30, "+01:00"))).isTrue();
        assertThat(validity.isWithin(at(FIRST_DAY, 0, 30, "Z"))).isFalse();
    }

    /**
     * A validity from the first to the last date that checks a time by default.
     */
    private record Dates(LocalDate first, LocalDate last) implements Validity {

        @Override
        public LocalDate getStartDate() {
            return first;
        }

        @Override
        public LocalDate getEndDate() {
            return last;
        }

        @Override
        public boolean isWithin(LocalDate date) {
            return !date.isBefore(first) && !date.isAfter(last);
        }
    }
}
