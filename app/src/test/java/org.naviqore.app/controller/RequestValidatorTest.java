package org.naviqore.app.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.naviqore.app.exception.InvalidDateTimeException;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.service.PublicTransitService;
import org.naviqore.service.PublicTransitServiceFactory;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.timetable.type.ServiceDayTime;

import java.io.IOException;
import java.time.*;
import java.util.EnumSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A time lies within the validity of the schedule if its date in the time zone of the schedule does, so that the same
 * instant is accepted or refused in whatever offset it is written.
 */
class RequestValidatorTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Europe/Zurich");
    private static final LocalDate FIRST_DAY = LocalDate.of(2026, Month.DECEMBER, 14);
    private static final LocalDate LAST_DAY = LocalDate.of(2026, Month.DECEMBER, 20);

    private PublicTransitService service;

    /**
     * A time in the time zone of the schedule, written in the given offset.
     */
    private static OffsetDateTime at(LocalDate date, int hour, int minute, String offset) {
        return date.atTime(hour, minute).atZone(ZONE_ID).withZoneSameInstant(ZoneOffset.of(offset)).toOffsetDateTime();
    }

    @BeforeEach
    void setUp() throws IOException, InterruptedException {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), FIRST_DAY, LAST_DAY);
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        builder.addRoute("route", "agency", "1", "A - B", RouteType.parse(3));
        builder.addTrip("trip", "route", "daily", "B");
        builder.addStopTime("trip", "A", ServiceDayTime.parse("08:00:00"), ServiceDayTime.parse("08:00:00"));
        builder.addStopTime("trip", "B", ServiceDayTime.parse("08:10:00"), ServiceDayTime.parse("08:10:00"));
        GtfsSchedule schedule = builder.build();

        service = new PublicTransitServiceFactory(
                ServiceConfig.builder().timetableRepository(() -> schedule).build()).create();
    }

    private OffsetDateTime validate(OffsetDateTime dateTime) {
        return RequestValidator.validateAndSetDefaultDateTime(dateTime, service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"+01:00", "Z", "+03:00"})
    void firstDayAfterMidnight_isWithin(String offset) {
        // in UTC, 23:30 on the day before
        OffsetDateTime dateTime = at(FIRST_DAY, 0, 30, offset);

        assertThat(validate(dateTime)).isEqualTo(dateTime);
    }

    @ParameterizedTest
    @ValueSource(strings = {"+01:00", "Z", "+03:00"})
    void dayBeforeTheFirst_isOutside(String offset) {
        // in +03:00, 01:30 on the first day
        OffsetDateTime dateTime = at(FIRST_DAY.minusDays(1), 23, 30, offset);

        assertThatThrownBy(() -> validate(dateTime)).isInstanceOf(InvalidDateTimeException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"+01:00", "Z", "+03:00"})
    void lastDayBeforeMidnight_isWithin(String offset) {
        // in +03:00, 01:30 on the day after
        OffsetDateTime dateTime = at(LAST_DAY, 23, 30, offset);

        assertThat(validate(dateTime)).isEqualTo(dateTime);
    }

    @ParameterizedTest
    @ValueSource(strings = {"+01:00", "Z", "+03:00"})
    void dayAfterTheLastAfterMidnight_isOutside(String offset) {
        // in UTC, 23:30 on the last day
        OffsetDateTime dateTime = at(LAST_DAY.plusDays(1), 0, 30, offset);

        assertThatThrownBy(() -> validate(dateTime)).isInstanceOf(InvalidDateTimeException.class);
    }

    @Test
    void timeOutside_isNamedWithItsOffset() {
        OffsetDateTime dateTime = at(LAST_DAY.plusDays(1), 0, 30, "Z");

        assertThatThrownBy(() -> validate(dateTime)).hasMessageContaining("'2026-12-20T23:30:00Z'");
    }
}
