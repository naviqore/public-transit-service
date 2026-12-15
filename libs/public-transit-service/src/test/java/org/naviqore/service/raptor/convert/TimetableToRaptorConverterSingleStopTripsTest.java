package org.naviqore.service.raptor.convert;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.raptor.*;
import org.naviqore.raptor.router.RaptorConfig;
import org.naviqore.timetable.type.ServiceDayTime;

import java.time.*;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Trips with a single stop time, such as the sample trips of the MBTA feed of Boston, go nowhere: RAPTOR never rides
 * them, and they keep neither the router from being built nor the other trips from being ridden.
 */
class TimetableToRaptorConverterSingleStopTripsTest {

    private final GtfsScheduleBuilder builder = GtfsSchedule.builder();

    private static ServiceDayTime time(String time) {
        return ServiceDayTime.parse(time + ":00");
    }

    @Test
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void tripsOfASingleStopNextToOtherTrips_areNeverRidden() {
        LocalDate startDate = LocalDate.of(2026, Month.DECEMBER, 1);
        builder.addAgency("agency", "Agency", "", ZoneId.of("America/New_York"));
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), startDate, startDate.plusMonths(1));
        builder.addStop("A", "A", 42.35, -71.06);
        builder.addStop("B", "B", 42.36, -71.06);
        builder.addRoute("R", "agency", "R", "R", RouteType.parse(3));
        builder.addTrip("ride", "R", "daily", "B");
        builder.addStopTime("ride", "A", time("08:00"), time("08:00"));
        builder.addStopTime("ride", "B", time("08:10"), time("08:10"));
        // two trips of the route that call at A only, the first departing before the trip from A to B
        builder.addTrip("single1", "R", "daily", "A");
        builder.addStopTime("single1", "A", time("07:58"), time("07:58"));
        builder.addTrip("single2", "R", "daily", "A");
        builder.addStopTime("single2", "A", time("08:05"), time("08:05"));
        RaptorAlgorithm raptor = new TimetableToRaptorConverter(RaptorConfig.defaults(), builder.build()).run();

        Map<String, OffsetDateTime> sourceStops = Map.of("A", OffsetDateTime.parse("2026-12-10T07:55-05:00"));
        List<Connection> connections = raptor.connectionQuery(sourceStops, Map.of("B", 0), TimeType.DEPARTURE,
                QueryConfig.defaults());

        assertThat(connections).hasSize(1);
        assertThat(connections.getFirst().getRouteLegs()).extracting(Leg::getTripId).containsExactly("ride");
    }
}
