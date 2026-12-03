package org.naviqore.service.raptor.convert;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.raptor.QueryConfig;
import org.naviqore.raptor.router.RaptorTripMaskProvider;
import org.naviqore.timetable.realtime.RealtimeUpdate;
import org.naviqore.timetable.realtime.StopTimeUpdate;
import org.naviqore.timetable.realtime.TripUpdate;
import org.naviqore.timetable.type.ServiceDayTime;
import org.naviqore.utils.cache.EvictionCache;

import java.time.*;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The trip masks with a realtime update, with which a query routes, or as scheduled, without it: they differ, and so do
 * the service ids, only on a day with changes.
 */
class TimetableTripMaskProviderRealtimeTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Europe/Zurich");
    private static final LocalDate DAY = LocalDate.of(2026, Month.DECEMBER, 14);
    private static final LocalDate OTHER_DAY = DAY.plusDays(1);
    private static final QueryConfig REALTIME = QueryConfig.defaults();
    private static final QueryConfig SCHEDULED = QueryConfig.builder().realtime(false).build();
    private static final String ROUTE = "route";
    private static final String REALTIME_ROUTE = RealtimeTrips.getRouteId(ROUTE);

    private TimetableTripMaskProvider provider;

    private static boolean[] mask(RaptorTripMaskProvider.DayTripMask dayTripMask, String routeId) {
        return dayTripMask.tripMask().get(routeId).routeTripMask();
    }

    @BeforeEach
    void setUp() {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), DAY.minusDays(7), DAY.plusDays(7));
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        builder.addRoute("line", "agency", "1", "A - B", RouteType.parse(3));
        builder.addTrip("trip", "line", "daily", "B");
        builder.addStopTime("trip", "A", ServiceDayTime.parse("10:00:00"), ServiceDayTime.parse("10:00:00"));
        builder.addStopTime("trip", "B", ServiceDayTime.parse("10:10:00"), ServiceDayTime.parse("10:10:00"));
        GtfsSchedule schedule = builder.build();

        TripUpdate delayed = new TripUpdate("trip", DAY, false,
                List.of(new StopTimeUpdate(ServiceDayTime.parse("10:05:00"), ServiceDayTime.parse("10:05:00"), false),
                        new StopTimeUpdate(ServiceDayTime.parse("10:15:00"), ServiceDayTime.parse("10:15:00"), false)));
        RealtimeTrips realtimeTrips = new RealtimeTrips(schedule,
                new RealtimeUpdate(Instant.parse("2026-12-14T08:00:00Z"), List.of(delayed)));
        String realtimeTripId = realtimeTrips.getRealtimeTrips("trip").getFirst().id();

        provider = new TimetableTripMaskProvider(schedule, realtimeTrips, 10, EvictionCache.Strategy.LRU);
        provider.setTripIds(Map.of(ROUTE, new String[]{"trip"}, REALTIME_ROUTE, new String[]{realtimeTripId}));
    }

    @Test
    void dayWithChanges_runsTheRealtimeTrip_orTheTripAsScheduled() {
        assertThat(mask(provider.getDayTripMask(DAY, REALTIME), ROUTE)).containsExactly(false);
        assertThat(mask(provider.getDayTripMask(DAY, REALTIME), REALTIME_ROUTE)).containsExactly(true);
        assertThat(mask(provider.getDayTripMask(DAY, SCHEDULED), ROUTE)).containsExactly(true);
        assertThat(mask(provider.getDayTripMask(DAY, SCHEDULED), REALTIME_ROUTE)).containsExactly(false);
    }

    @Test
    void dayWithoutChanges_runsTheTripAsScheduled_eitherWay() {
        for (QueryConfig queryConfig : List.of(REALTIME, SCHEDULED)) {
            assertThat(mask(provider.getDayTripMask(OTHER_DAY, queryConfig), ROUTE)).containsExactly(true);
            assertThat(mask(provider.getDayTripMask(OTHER_DAY, queryConfig), REALTIME_ROUTE)).containsExactly(false);
        }
    }

    @Test
    void serviceIds_differOnlyOnADayWithChanges() {
        String scheduled = provider.getServiceIdForDate(OTHER_DAY, REALTIME);

        assertThat(provider.getServiceIdForDate(OTHER_DAY, SCHEDULED)).isEqualTo(scheduled);
        assertThat(provider.getServiceIdForDate(DAY, SCHEDULED)).isEqualTo(scheduled);
        assertThat(provider.getServiceIdForDate(DAY, REALTIME)).isNotEqualTo(scheduled);
        assertThat(provider.getServiceIdForDate(DAY)).isEqualTo(provider.getServiceIdForDate(DAY, REALTIME));
        assertThat(provider.getDayTripMask(DAY, SCHEDULED).serviceId()).isEqualTo(scheduled);
    }

}
