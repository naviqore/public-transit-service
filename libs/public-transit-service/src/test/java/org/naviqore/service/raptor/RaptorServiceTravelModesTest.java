package org.naviqore.service.raptor;

import org.junit.jupiter.api.Test;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.service.PublicTransitService;
import org.naviqore.service.PublicTransitServiceFactory;
import org.naviqore.service.TravelMode;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.timetable.type.ServiceDayTime;

import java.io.IOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.ZoneId;
import java.util.EnumSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The travel modes of a schedule are those of its routes with trips, which the router knows, each once.
 */
class RaptorServiceTravelModesTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Europe/Zurich");
    private static final LocalDate MONDAY = LocalDate.of(2026, Month.DECEMBER, 14);

    private static void addRouteWithTrip(GtfsScheduleBuilder builder, String id, int routeType) {
        builder.addRoute(id, "agency", id, "A - B", RouteType.parse(routeType));
        builder.addTrip(id, id, "daily", "B");
        builder.addStopTime(id, "A", ServiceDayTime.parse("08:00:00"), ServiceDayTime.parse("08:00:00"));
        builder.addStopTime(id, "B", ServiceDayTime.parse("08:10:00"), ServiceDayTime.parse("08:10:00"));
    }

    @Test
    void travelModesOfRoutesWithTrips_eachOnceInTheOrderOfTravelMode() throws IOException, InterruptedException {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), MONDAY, MONDAY.plusDays(6));
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        // two tram routes and a bus route with a trip, a rail route without one
        addRouteWithTrip(builder, "tram-1", 0);
        addRouteWithTrip(builder, "bus", 3);
        addRouteWithTrip(builder, "tram-2", 0);
        builder.addRoute("rail", "agency", "S1", "A - B", RouteType.parse(2));
        GtfsSchedule schedule = builder.build();

        PublicTransitService service = new PublicTransitServiceFactory(
                ServiceConfig.builder().timetableRepository(() -> schedule).build()).create();

        assertThat(service.getTravelModes()).containsExactly(TravelMode.BUS, TravelMode.TRAM);
    }

}
