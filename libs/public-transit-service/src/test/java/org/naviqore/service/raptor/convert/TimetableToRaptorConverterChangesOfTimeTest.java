package org.naviqore.service.raptor.convert;

import org.junit.jupiter.api.Test;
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
 * The trips of a route keep their order over each change of time while the timetable is valid, also over one the zone
 * of the route has no rule for: Morocco sets its clocks by Ramadan, on dates its zone lists one by one. On 22 March
 * 2026 they go forward from 02:00 to 03:00, so that service day begins 23 hours after the day before.
 */
class TimetableToRaptorConverterChangesOfTimeTest {

    private final GtfsScheduleBuilder builder = GtfsSchedule.builder();

    private static ServiceDayTime time(String time) {
        return ServiceDayTime.parse(time + ":00");
    }

    /**
     * Adds a trip of a route from one stop to another.
     */
    private void addTrip(String routeId, String tripId, String from, String departure, String to, String arrival) {
        builder.addTrip(tripId, routeId, "daily", to);
        builder.addStopTime(tripId, from, time(departure), time(departure));
        builder.addStopTime(tripId, to, time(arrival), time(arrival));
    }

    @Test
    void aTripOvertakingTheTripOfTheDayBeforeAsTheClocksGoForward_isTaken() {
        LocalDate startDate = LocalDate.of(2026, Month.MARCH, 1);
        builder.addAgency("agency", "Agency", "", ZoneId.of("Africa/Casablanca"));
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), startDate, startDate.plusMonths(1));
        builder.addStop("A", "A", 33.57, -7.59);
        builder.addStop("B", "B", 33.59, -7.61);
        builder.addStop("C", "C", 33.61, -7.63);
        builder.addRoute("R", "agency", "R", "R", RouteType.parse(3));
        builder.addRoute("L", "agency", "L", "L", RouteType.parse(3));
        // on 22 March the slow trip of the day before runs from 04:00 to 04:40, and the fast trip of the day from 04:05
        // to 04:15, in time for the trip from B
        addTrip("R", "slow", "A", "27:00", "B", "27:40");
        addTrip("R", "fast", "A", "04:05", "B", "04:15");
        addTrip("L", "last", "B", "04:20", "C", "04:35");
        RaptorAlgorithm raptor = new TimetableToRaptorConverter(RaptorConfig.defaults(), builder.build()).run();

        Map<String, OffsetDateTime> sourceStops = Map.of("A", OffsetDateTime.parse("2026-03-22T04:00+01:00"));
        List<Connection> connections = raptor.connectionQuery(sourceStops, Map.of("C", 0), TimeType.DEPARTURE,
                QueryConfig.defaults());

        OffsetDateTime arrival = OffsetDateTime.parse("2026-03-22T04:35+01:00");
        assertThat(connections).hasSize(1);
        assertThat(connections.getFirst().getRouteLegs()).extracting(Leg::getTripId).containsExactly("fast", "last");
        assertThat(connections.getFirst().getArrivalTime()).isAtSameInstantAs(arrival);
    }
}
