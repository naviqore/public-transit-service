package org.naviqore.service.raptor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.naviqore.gtfs.schedule.GtfsScheduleReader;
import org.naviqore.service.Connection;
import org.naviqore.service.PublicTransitLeg;
import org.naviqore.service.PublicTransitService;
import org.naviqore.service.TimeType;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.service.exception.ConnectionRoutingException;
import org.naviqore.service.exception.StopNotFoundException;
import org.naviqore.service.repo.TimetableRepository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Trips linked in a feed without the stops of the transfer (GTFS {@code transfer_type} 4 from a trip to a trip): the
 * vehicle continues from the last stop of the one as the other from its first stop, on the same service day, also where
 * the other trip calls at that stop again a day later.
 */
class RaptorServiceLinkedTripsIT {

    private PublicTransitService service;

    private static OffsetDateTime at(int day, String time) {
        return OffsetDateTime.parse("2026-01-" + day + "T" + time + "Z");
    }

    private static void assertRides(Connection connection, int departureDay) {
        List<PublicTransitLeg> rides = connection.getLegs().stream().map(PublicTransitLeg.class::cast).toList();
        assertEquals(2, rides.size());
        assertEquals("T1", rides.getFirst().getTrip().getId());
        assertEquals(at(departureDay, "08:00:00"), rides.getFirst().getDeparture().getDepartureTime());
        assertEquals("T2", rides.getLast().getTrip().getId());
        assertEquals("P", rides.getLast().getDeparture().getStop().getId());
        assertEquals(at(departureDay, "08:11:00"), rides.getLast().getDeparture().getDepartureTime());
        assertEquals(at(departureDay + 1, "08:11:15"), rides.getLast().getArrival().getArrivalTime());
    }

    @BeforeEach
    void setUp(@TempDir Path directory) throws IOException, InterruptedException {
        // T1 runs S - P at 08:00, reaching P at 08:10; T2 runs P - Y - P - Z, leaving P at 08:11 and, a day later, at
        // 08:10:30; both run every day, and P is called at only to stay on board
        Files.writeString(directory.resolve("agency.txt"), """
                agency_id,agency_name,agency_url,agency_timezone
                AG,Agency,https://example.org,UTC
                """);
        Files.writeString(directory.resolve("calendar.txt"), """
                service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
                A,1,1,1,1,1,1,1,20260101,20260131
                """);
        Files.writeString(directory.resolve("routes.txt"), """
                agency_id,route_id,route_short_name,route_long_name,route_type
                AG,R1,F,Feeder,2
                AG,R2,L,Loop,2
                """);
        Files.writeString(directory.resolve("trips.txt"), """
                route_id,service_id,trip_id
                R1,A,T1
                R2,A,T2
                """);
        Files.writeString(directory.resolve("stops.txt"), """
                stop_id,stop_name,stop_lat,stop_lon
                S,Start,47,8
                P,Platform,47.1,8
                Y,Intermediate,47.2,8
                Z,Target,47.4,8
                """);
        Files.writeString(directory.resolve("stop_times.txt"), """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time,pickup_type,drop_off_type
                T1,S,1,08:00:00,08:00:00,0,1
                T1,P,2,08:10:00,08:10:00,1,0
                T2,P,1,08:11:00,08:11:00,1,1
                T2,Y,2,08:15:00,08:15:00,0,0
                T2,P,3,32:10:30,32:10:30,1,1
                T2,Z,4,32:11:15,32:11:15,1,0
                """);
        Files.writeString(directory.resolve("transfers.txt"), """
                from_trip_id,to_trip_id,transfer_type
                T1,T2,4
                """);
        TimetableRepository repo = () -> new GtfsScheduleReader().read(directory.toString());
        service = new RaptorServiceInitializer(ServiceConfig.builder().timetableRepository(repo).build()).get();
    }

    private List<Connection> route(OffsetDateTime time,
                                   TimeType timeType) throws StopNotFoundException, ConnectionRoutingException {
        return service.getConnections(service.getStopById("S"), service.getStopById("Z"), time, timeType,
                ConnectionQueryConfig.defaults());
    }

    @Test
    void departing_continuesAsTheTripOfTheSameServiceDayFromItsFirstStop() throws Exception {
        // the T2 of the day before leaves P half a minute after T1 arrives, at its second call: another vehicle
        List<Connection> connections = route(at(12, "08:00:00"), TimeType.DEPARTURE);

        assertEquals(1, connections.size());
        assertRides(connections.getFirst(), 12);
    }

    @Test
    void arriving_continuesAsTheTripOfTheSameServiceDayFromItsFirstStop() throws Exception {
        List<Connection> connections = route(at(12, "08:11:15"), TimeType.ARRIVAL);

        assertEquals(1, connections.size());
        assertRides(connections.getFirst(), 11);
    }
}
