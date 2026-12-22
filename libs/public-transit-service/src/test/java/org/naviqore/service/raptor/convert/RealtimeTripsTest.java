package org.naviqore.service.raptor.convert;

import org.junit.jupiter.api.Test;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.realtime.RealtimeUpdate;
import org.naviqore.timetable.realtime.StopTimeUpdate;
import org.naviqore.timetable.realtime.TripUpdate;
import org.naviqore.timetable.type.ServiceDayTime;

import java.time.*;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

class RealtimeTripsTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Europe/Zurich");
    private static final LocalDate DAY = LocalDate.of(2026, Month.DECEMBER, 14);
    private static final Instant TIMESTAMP = DAY.atTime(9, 0).atZone(ZONE_ID).toInstant();

    // a timetable whose trip T calls at the first of the stops A, B and C, a minute apart
    private static Timetable timetable(int numberOfStops) {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), DAY.minusDays(7), DAY.plusDays(7));
        builder.addRoute("route", "agency", "1", "A - C", RouteType.parse(3));
        builder.addTrip("T", "route", "daily", "C");
        List<String> stopIds = List.of("A", "B", "C");
        for (int i = 0; i < numberOfStops; i++) {
            builder.addStop(stopIds.get(i), stopIds.get(i), 47.0, 8.0 + i / 100.0);
            ServiceDayTime time = new ServiceDayTime(10, i, 0);
            builder.addStopTime("T", stopIds.get(i), time, time);
        }
        return builder.build();
    }

    // trip T of a timetable five minutes late at each of its stops
    private static RealtimeTrips late(Timetable timetable) {
        List<StopTimeUpdate> stopTimeUpdates = Objects.requireNonNull(timetable.getTrips().get("T"))
                .getStopTimes()
                .stream()
                .map(stopTime -> {
                    ServiceDayTime time = new ServiceDayTime(stopTime.arrival().getTotalSeconds() + 300);
                    return new StopTimeUpdate(time, time, false);
                })
                .toList();
        TripUpdate tripUpdate = new TripUpdate("T", DAY, false, stopTimeUpdates);
        return new RealtimeTrips(timetable, new RealtimeUpdate(TIMESTAMP, List.of(tripUpdate)));
    }

    @Test
    void updatesChangingATripAlike_haveTheSameChanges() {
        Timetable timetable = timetable(3);

        assertThat(late(timetable).hasSameChanges(late(timetable))).isTrue();
    }

    /**
     * Trip T of two timetables, as of two versions of the schedule, calls at the same first stops at the same times,
     * but calls at one stop more in one of them: the updates do not change it alike, compared either way.
     */
    @Test
    void updatesOfTripsOfTheSameIdWithOtherStopTimes_doNotHaveTheSameChanges() {
        RealtimeTrips shorter = late(timetable(2));
        RealtimeTrips longer = late(timetable(3));

        assertThat(shorter.hasSameChanges(longer)).isFalse();
        assertThat(longer.hasSameChanges(shorter)).isFalse();
    }
}
