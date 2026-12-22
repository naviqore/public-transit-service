package org.naviqore.service.raptor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.service.*;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.service.exception.ConnectionRoutingException;
import org.naviqore.service.exception.StopNotFoundException;
import org.naviqore.timetable.type.ServiceDayTime;

import java.io.IOException;
import java.time.*;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The travel modes of a GTFS schedule are those of its routes with trips, which the router knows, each once, and a
 * query rides the trips of those it chooses.
 */
class RaptorServiceTravelModesTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Europe/Zurich");
    private static final LocalDate MONDAY = LocalDate.of(2026, Month.DECEMBER, 14);

    private PublicTransitService service;

    // adds a route with a trip from A to B, which leaves at 08:00 plus the minutes given and takes 10 minutes
    private static void addRouteWithTrip(GtfsScheduleBuilder builder, String id, int routeType, int minutes) {
        ServiceDayTime departure = new ServiceDayTime(8, minutes, 0);
        ServiceDayTime arrival = new ServiceDayTime(8, minutes + 10, 0);
        builder.addRoute(id, "agency", id, "A - B", RouteType.parse(routeType));
        builder.addTrip(id, id, "daily", "B");
        builder.addStopTime(id, "A", departure, departure);
        builder.addStopTime(id, "B", arrival, arrival);
    }

    @BeforeEach
    void setUp() throws IOException, InterruptedException {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), MONDAY, MONDAY.plusDays(6));
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        // two tram routes and a bus route with a trip, a rail route without one
        addRouteWithTrip(builder, "tram-1", 0, 0);
        addRouteWithTrip(builder, "bus", 3, 10);
        addRouteWithTrip(builder, "tram-2", 0, 20);
        builder.addRoute("rail", "agency", "S1", "A - B", RouteType.parse(2));
        GtfsSchedule schedule = builder.build();

        service = new PublicTransitServiceFactory(
                ServiceConfig.builder().timetableRepository(() -> schedule).build()).create();
    }

    private List<String> routesOfConnections(
            Set<String> travelModes) throws StopNotFoundException, ConnectionRoutingException {
        ConnectionQueryConfig config = ConnectionQueryConfig.builder().travelModes(travelModes).build();
        OffsetDateTime time = MONDAY.atTime(7, 55).atZone(ZONE_ID).toOffsetDateTime();
        List<Connection> connections = service.getConnections(service.getStopById("A"), service.getStopById("B"), time,
                TimeType.DEPARTURE, config);

        return connections.stream()
                .map(connection -> connection.getLegs().getFirst())
                .map(leg -> ((PublicTransitLeg) leg).getTrip().getRoute().getId())
                .toList();
    }

    @Test
    void travelModesOfRoutesWithTrips_eachOnceInTheOrderOfTheSchedule() {
        assertThat(service.getTravelModes()).containsExactly(new TravelMode("BUS", "Bus", TravelModeCategory.BUS),
                new TravelMode("TRAM", "Tram", TravelModeCategory.TRAM));
    }

    @Test
    void connections_rideTheTripsOfTheChosenTravelModes() throws StopNotFoundException, ConnectionRoutingException {
        assertThat(routesOfConnections(Set.of())).containsExactly("tram-1");
        assertThat(routesOfConnections(Set.of("BUS"))).containsExactly("bus");
        assertThat(routesOfConnections(Set.of("TRAM"))).containsExactly("tram-1");
        assertThat(routesOfConnections(Set.of("BUS", "TRAM"))).containsExactly("tram-1");
    }

}
