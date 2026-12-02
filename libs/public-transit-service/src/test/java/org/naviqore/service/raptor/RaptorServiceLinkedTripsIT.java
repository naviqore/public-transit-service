package org.naviqore.service.raptor;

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
 * vehicle continues from the last stop of the one as the other from its first stop, on the same service day or on the
 * next one if the other leaves earlier in the day, also where the trips call at that stop a second time.
 */
class RaptorServiceLinkedTripsIT {

    /**
     * T1 runs S - P at 08:00, reaching P at 08:10; T2 runs P - Y - P - Z, leaving P at 08:11 and, a day later, at
     * 08:10:30; P is called at only to stay on board.
     */
    private static final String NEXT_TRIP_CALLING_AGAIN = """
            trip_id,stop_id,stop_sequence,arrival_time,departure_time,pickup_type,drop_off_type
            T1,S,1,08:00:00,08:00:00,0,1
            T1,P,2,08:10:00,08:10:00,1,0
            T2,P,1,08:11:00,08:11:00,1,1
            T2,Y,2,08:15:00,08:15:00,0,0
            T2,P,3,32:10:30,32:10:30,1,1
            T2,Z,4,32:11:15,32:11:15,1,0
            """;

    /**
     * T1 runs S - P - Y - P, calling at P at 12:00 and ending there at 23:58; T2 runs P - Y - P - Z, starting at P at
     * 00:04 and calling there again at 12:05; no one boards or alights at P.
     */
    private static final String BOTH_TRIPS_CALLING_TWICE = """
            trip_id,stop_id,stop_sequence,arrival_time,departure_time,pickup_type,drop_off_type
            T1,S,1,11:55:00,11:55:00,0,1
            T1,P,2,12:00:00,12:00:00,1,1
            T1,Y,3,18:00:00,18:00:00,1,1
            T1,P,4,23:58:00,23:58:00,1,0
            T2,P,1,00:04:00,00:04:00,1,1
            T2,Y,2,06:00:00,06:00:00,0,0
            T2,P,3,12:05:00,12:05:00,1,1
            T2,Z,4,12:15:00,12:15:00,1,0
            """;

    @TempDir
    Path directory;

    private static OffsetDateTime at(int day, String time) {
        return OffsetDateTime.parse("2026-01-" + day + "T" + time + "Z");
    }

    private static List<Connection> route(PublicTransitService service, OffsetDateTime time,
                                          TimeType timeType) throws StopNotFoundException, ConnectionRoutingException {
        return service.getConnections(service.getStopById("S"), service.getStopById("Z"), time, timeType,
                ConnectionQueryConfig.defaults());
    }

    /**
     * Asserts that a connection rides T1 from S and T2 from P to Z, at the given times.
     */
    private static void assertRides(List<Connection> connections, OffsetDateTime departure, OffsetDateTime change,
                                    OffsetDateTime arrival) {
        assertEquals(1, connections.size());
        List<PublicTransitLeg> rides = connections.getFirst()
                .getLegs()
                .stream()
                .map(PublicTransitLeg.class::cast)
                .toList();
        assertEquals(2, rides.size());
        assertEquals("T1", rides.getFirst().getTrip().getId());
        assertEquals(departure, rides.getFirst().getDeparture().getDepartureTime());
        assertEquals("T2", rides.getLast().getTrip().getId());
        assertEquals("P", rides.getLast().getDeparture().getStop().getId());
        assertEquals(change, rides.getLast().getDeparture().getDepartureTime());
        assertEquals(arrival, rides.getLast().getArrival().getArrivalTime());
    }

    /**
     * A service of the trips T1 and T2, which run every day and are linked, with the given stop times.
     */
    private PublicTransitService service(String stopTimes) throws IOException, InterruptedException {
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
        Files.writeString(directory.resolve("stop_times.txt"), stopTimes);
        Files.writeString(directory.resolve("transfers.txt"), """
                from_trip_id,to_trip_id,transfer_type
                T1,T2,4
                """);
        TimetableRepository repo = () -> new GtfsScheduleReader().read(directory.toString());
        return new RaptorServiceInitializer(ServiceConfig.builder().timetableRepository(repo).build()).get();
    }

    @Test
    void theNextTripCallingAgainADayLater_isContinuedFromItsFirstStop() throws Exception {
        // the T2 of the day before leaves P half a minute after T1 arrives, at its second call: another vehicle
        PublicTransitService service = service(NEXT_TRIP_CALLING_AGAIN);

        assertRides(route(service, at(12, "08:00:00"), TimeType.DEPARTURE), at(12, "08:00:00"), at(12, "08:11:00"),
                at(13, "08:11:15"));
        assertRides(route(service, at(12, "08:11:15"), TimeType.ARRIVAL), at(11, "08:00:00"), at(11, "08:11:00"),
                at(12, "08:11:15"));
    }

    @Test
    void bothTripsCallingTwice_areLinkedWhereTheOneEndsAndTheOtherStarts() throws Exception {
        // at midday both trips call at P five minutes apart, but the vehicle of T1 only continues as T2 at midnight
        PublicTransitService service = service(BOTH_TRIPS_CALLING_TWICE);

        assertRides(route(service, at(12, "11:55:00"), TimeType.DEPARTURE), at(12, "11:55:00"), at(13, "00:04:00"),
                at(13, "12:15:00"));
        assertRides(route(service, at(12, "12:15:00"), TimeType.ARRIVAL), at(11, "11:55:00"), at(12, "00:04:00"),
                at(12, "12:15:00"));
    }
}
