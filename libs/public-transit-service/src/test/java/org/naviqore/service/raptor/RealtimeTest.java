package org.naviqore.service.raptor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.service.*;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.service.exception.TripNotActiveException;
import org.naviqore.service.exception.TripNotFoundException;
import org.naviqore.timetable.realtime.RealtimeUpdate;
import org.naviqore.timetable.realtime.StopTimeUpdate;
import org.naviqore.timetable.realtime.TripUpdate;
import org.naviqore.timetable.type.PickupDropOffType;
import org.naviqore.timetable.type.ServiceDayTime;
import org.naviqore.timetable.type.TransferType;
import org.naviqore.utils.spatial.GeoCoordinate;

import java.io.IOException;
import java.time.*;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

/**
 * The service with a realtime update: it routes at the expected times, and answers with the scheduled times and the
 * expected times beside them, unless a query is answered as scheduled.
 */
class RealtimeTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Europe/Zurich");
    private static final LocalDate DAY = LocalDate.of(2026, Month.DECEMBER, 14);
    private static final Instant TIMESTAMP = DAY.atTime(9, 0).atZone(ZONE_ID).toInstant();

    private GtfsSchedule schedule;
    private Instant timestamp;
    private List<TripUpdate> tripUpdates;
    private RaptorService service;

    private static OffsetDateTime at(int hour, int minute) {
        return DAY.atTime(hour, minute).atZone(ZONE_ID).toOffsetDateTime();
    }

    private static void addTrip(GtfsScheduleBuilder builder, String id, String... stopsAndTimes) {
        builder.addTrip(id, "route", "daily", "C");
        for (int i = 0; i < stopsAndTimes.length; i += 2) {
            ServiceDayTime time = ServiceDayTime.parse(stopsAndTimes[i + 1]);
            builder.addStopTime(id, stopsAndTimes[i], time, time);
        }
    }

    // the scheduled times of a trip, shifted by a delay in minutes, at its stops from the given index on
    private static TripUpdate delayed(org.naviqore.timetable.model.Trip trip, int from, int minutes) {
        return delayed(trip, DAY, from, minutes);
    }

    private static TripUpdate delayed(org.naviqore.timetable.model.Trip trip, LocalDate serviceDay, int from,
                                      int minutes) {
        List<StopTimeUpdate> stopTimeUpdates = new ArrayList<>();
        for (int i = 0; i < trip.getStopTimes().size(); i++) {
            int shift = i < from ? 0 : minutes * 60;
            org.naviqore.timetable.model.StopTime stopTime = trip.getStopTimes().get(i);
            stopTimeUpdates.add(new StopTimeUpdate(new ServiceDayTime(stopTime.arrival().getTotalSeconds() + shift),
                    new ServiceDayTime(stopTime.departure().getTotalSeconds() + shift), false));
        }
        return new TripUpdate(trip.getId(), serviceDay, false, stopTimeUpdates);
    }

    // the first trip five minutes late at A and B, and at C as scheduled, with or without data
    private static TripUpdate lateUpToC(boolean noDataAtC) {
        List<StopTimeUpdate> stopTimeUpdates = List.of(
                new StopTimeUpdate(ServiceDayTime.parse("10:05:00"), ServiceDayTime.parse("10:05:00"), false),
                new StopTimeUpdate(ServiceDayTime.parse("10:15:00"), ServiceDayTime.parse("10:15:00"), false),
                new StopTimeUpdate(ServiceDayTime.parse("10:20:00"), ServiceDayTime.parse("10:20:00"), false,
                        noDataAtC));
        return new TripUpdate("first", DAY, false, stopTimeUpdates);
    }

    private static Transfer walk(Connection connection) {
        assertThat(connection.getLegs()).hasSize(3);
        return (Transfer) connection.getLegs().get(1);
    }

    /**
     * A schedule of stops A, B and C, with a route to add trips to.
     */
    private static GtfsScheduleBuilder scheduleBuilder() {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), DAY.minusDays(7), DAY.plusDays(7));
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        builder.addStop("C", "C", 47.2, 8.0);
        builder.addRoute("route", "agency", "1", "A - C", RouteType.parse(3));
        return builder;
    }

    private static void addStopTime(GtfsScheduleBuilder builder, String tripId, String stopId, String time,
                                    PickupDropOffType pickupType, PickupDropOffType dropOffType) {
        ServiceDayTime serviceDayTime = ServiceDayTime.parse(time);
        builder.addStopTime(tripId, stopId, serviceDayTime, serviceDayTime, pickupType, dropOffType);
    }

    @BeforeEach
    void setUp() throws IOException, InterruptedException {
        timestamp = TIMESTAMP;
        tripUpdates = new ArrayList<>();
        GtfsScheduleBuilder builder = scheduleBuilder();
        addTrip(builder, "first", "A", "10:00:00", "B", "10:10:00", "C", "10:20:00");
        addTrip(builder, "second", "A", "10:30:00", "B", "10:40:00", "C", "10:50:00");
        setUp(builder);
    }

    /**
     * Sets up the service with the schedule of a builder, without a realtime update.
     */
    private void setUp(GtfsScheduleBuilder builder) throws IOException, InterruptedException {
        schedule = builder.build();
        service = new RaptorServiceInitializer(ServiceConfig.builder()
                .timetableRepository(() -> schedule)
                .realtimeRepository(_ -> new RealtimeUpdate(timestamp, tripUpdates))
                .build()).get();
    }

    private org.naviqore.timetable.model.Trip trip(String id) {
        return schedule.getTrips().get(id);
    }

    private Connection connection(String from, String to, OffsetDateTime time) throws Exception {
        return connection(from, to, time, TimeType.DEPARTURE, RealtimeMode.REALTIME);
    }

    private Connection connection(String from, String to, OffsetDateTime time, TimeType timeType,
                                  RealtimeMode realtimeMode) throws Exception {
        List<Connection> connections = service.getConnections(service.getStopById(from), service.getStopById(to), time,
                timeType, ConnectionQueryConfig.builder().realtimeMode(realtimeMode).build());
        assertThat(connections).hasSize(1);
        return connections.getFirst();
    }

    private PublicTransitLeg ride(Connection connection) {
        assertThat(connection.getLegs()).hasSize(1);
        return (PublicTransitLeg) connection.getLegs().getFirst();
    }

    /**
     * Sets up a feeder from A to B, a walk from B to D nearby, and a connecting trip from D to C.
     */
    private void setUpWalkBetweenTrips() throws IOException, InterruptedException {
        GtfsScheduleBuilder builder = scheduleBuilder();
        builder.addStop("D", "D", 47.101, 8.0);
        addTrip(builder, "feeder", "A", "10:00:00", "B", "10:10:00");
        addTrip(builder, "connecting", "D", "10:20:00", "C", "10:30:00");
        setUp(builder);
    }

    @Test
    void delayedTrip_isRiddenAtItsExpectedTimes_givenBesideItsScheduledTimes() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 5));
        service = service.withRealtime();

        Connection connection = connection("A", "C", at(10, 0));
        PublicTransitLeg ride = ride(connection);

        assertThat(ride.getTrip().getId()).isEqualTo("first");
        assertThat(ride.getTrip().isRealtime()).isTrue();
        assertThat(ride.getDeparture().getDepartureTime()).isEqualTo(at(10, 0));
        assertThat(ride.getDeparture().getExpectedDepartureTime()).contains(at(10, 5));
        assertThat(ride.getArrival().getArrivalTime()).isEqualTo(at(10, 20));
        assertThat(ride.getArrival().getExpectedArrivalTime()).contains(at(10, 25));
        assertThat(connection.getDepartureTime()).isEqualTo(at(10, 0));
        assertThat(connection.getExpectedDepartureTime()).contains(at(10, 5));
        assertThat(connection.getArrivalTime()).isEqualTo(at(10, 20));
        assertThat(connection.getExpectedArrivalTime()).contains(at(10, 25));
        assertThat(service.getRealtimeUpdatedAt()).contains(TIMESTAMP);
    }

    @Test
    void tripWithoutUpdate_hasNoExpectedTimes() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 5));
        service = service.withRealtime();

        Connection connection = connection("A", "C", at(10, 25));
        PublicTransitLeg ride = ride(connection);

        assertThat(ride.getTrip().getId()).isEqualTo("second");
        assertThat(ride.getTrip().isRealtime()).isFalse();
        assertThat(ride.getDeparture().getExpectedDepartureTime()).isEmpty();
        assertThat(ride.getArrival().getExpectedArrivalTime()).isEmpty();
        assertThat(connection.getExpectedDepartureTime()).isEmpty();
        assertThat(connection.getExpectedArrivalTime()).isEmpty();
    }

    @Test
    void delayedTrip_isMissedWhereItLeftEarlierThanExpected() throws Exception {
        tripUpdates.add(delayed(trip("first"), 1, 5));
        service = service.withRealtime();

        // the trip leaves B at 10:15 instead of 10:10
        assertThat(ride(connection("B", "C", at(10, 12))).getTrip().getId()).isEqualTo("first");
        assertThat(ride(connection("B", "C", at(10, 16))).getTrip().getId()).isEqualTo("second");
    }

    @Test
    void canceledTrip_isNotRidden_butGivenAsCanceled() throws Exception {
        tripUpdates.add(TripUpdate.canceled("first", DAY));
        service = service.withRealtime();

        assertThat(ride(connection("A", "C", at(10, 0))).getTrip().getId()).isEqualTo("second");

        Trip trip = service.getTripById("first", DAY);
        assertThat(trip.isCanceled()).isTrue();
        assertThat(trip.getStopTimes().getFirst().getDepartureTime()).isEqualTo(at(10, 0));
        assertThat(trip.getStopTimes()).allSatisfy(
                stopTime -> assertThat(stopTime.getExpectedDepartureTime()).isEmpty());

        List<StopTime> departures = service.getStopTimes(service.getStopById("A"), at(9, 0), at(11, 0),
                TimeType.DEPARTURE, StopScope.STRICT, RealtimeMode.REALTIME);
        assertThat(departures).extracting(stopTime -> stopTime.getTrip().getId(),
                        stopTime -> stopTime.getTrip().isCanceled())
                .containsExactly(tuple("first", true), tuple("second", false));
    }

    @Test
    void deletedTrip_isNeitherRiddenNorShown() throws Exception {
        tripUpdates.add(TripUpdate.deleted("first", DAY));
        service = service.withRealtime();

        assertThat(ride(connection("A", "C", at(10, 0))).getTrip().getId()).isEqualTo("second");
        assertThatThrownBy(() -> service.getTripById("first", DAY)).isInstanceOf(TripNotActiveException.class);
        assertThat(service.getStopTimes(service.getStopById("A"), at(9, 0), at(11, 0), TimeType.DEPARTURE,
                StopScope.STRICT, RealtimeMode.REALTIME)).extracting(stopTime -> stopTime.getTrip().getId())
                .containsExactly("second");
    }

    @Test
    void stopTheUpdateHasNoDataFor_hasNoExpectedTimes() throws Exception {
        // delayed at A and B, and without data at C, where it is expected as scheduled
        List<StopTimeUpdate> stopTimeUpdates = new ArrayList<>(delayed(trip("first"), 0, 5).stopTimeUpdates());
        org.naviqore.timetable.model.StopTime last = trip("first").getStopTimes().getLast();
        stopTimeUpdates.set(2, new StopTimeUpdate(last.arrival(), last.departure(), false, true));
        tripUpdates.add(new TripUpdate("first", DAY, false, stopTimeUpdates));
        service = service.withRealtime();

        assertThat(service.getTripById("first", DAY).getStopTimes()).extracting(
                        stopTime -> stopTime.getExpectedArrivalTime().orElse(null))
                .containsExactly(at(10, 5), at(10, 15), null);
        PublicTransitLeg ride = ride(connection("A", "C", at(10, 0)));
        assertThat(ride.getDeparture().getExpectedDepartureTime()).contains(at(10, 5));
        assertThat(ride.getArrival().getArrivalTime()).isEqualTo(at(10, 20));
        assertThat(ride.getArrival().getExpectedArrivalTime()).isEmpty();
    }

    @Test
    void skippedStop_isNeitherBoardedNorLeft() throws Exception {
        List<StopTimeUpdate> scheduled = trip("first").getStopTimes()
                .stream()
                .map(stopTime -> new StopTimeUpdate(stopTime.arrival(), stopTime.departure(),
                        stopTime.stop().getId().equals("B")))
                .toList();
        tripUpdates.add(new TripUpdate("first", DAY, false, scheduled));
        service = service.withRealtime();

        assertThat(ride(connection("B", "C", at(10, 0))).getTrip().getId()).isEqualTo("second");
        assertThat(ride(connection("A", "B", at(10, 0))).getTrip().getId()).isEqualTo("second");
        assertThat(service.getTripById("first", DAY).getStopTimes()).extracting(StopTime::isSkipped)
                .containsExactly(false, true, false);
    }

    @Test
    void tripAtAStopTwiceAtTheSameTime_isRiddenFromTheCallItDoesNotSkip() throws Exception {
        GtfsScheduleBuilder builder = scheduleBuilder();
        addTrip(builder, "loop", "A", "10:00:00", "B", "10:05:00", "A", "10:10:00", "C", "10:20:00");
        setUp(builder);
        // late, the trip skips its first call at A and B, so that it is at A at 10:10 twice
        ServiceDayTime late = ServiceDayTime.parse("10:10:00");
        ServiceDayTime end = ServiceDayTime.parse("10:20:00");
        tripUpdates.add(new TripUpdate("loop", DAY, false,
                List.of(new StopTimeUpdate(late, late, true), new StopTimeUpdate(late, late, true),
                        new StopTimeUpdate(late, late, false), new StopTimeUpdate(end, end, false))));
        service = service.withRealtime();

        PublicTransitLeg ride = ride(connection("A", "C", at(10, 0)));

        assertThat(ride.getDeparture().isSkipped()).isFalse();
        assertThat(ride.getDeparture().getDepartureTime()).isEqualTo(at(10, 10));
        assertThat(ride.getDeparture().getExpectedDepartureTime()).contains(at(10, 10));
    }

    /**
     * A bus is at X twice, first letting no one board, and late so that it leaves X at 08:10 both times. It lets no one
     * alight at its last stop H, where it continues as the onward trip: a rider from X to Z boards at its second call.
     */
    @Test
    void rideStayingOnBoardAtItsEnd_startsAtACallThatServesItsStart() throws Exception {
        GtfsScheduleBuilder builder = scheduleBuilder();
        builder.addStop("X", "X", 47.05, 8.0);
        builder.addStop("H", "H", 47.15, 8.0);
        builder.addTrip("bus", "route", "daily", "H");
        addStopTime(builder, "bus", "A", "08:00:00", PickupDropOffType.REGULAR, PickupDropOffType.REGULAR);
        addStopTime(builder, "bus", "X", "08:05:00", PickupDropOffType.NOT_AVAILABLE, PickupDropOffType.REGULAR);
        addStopTime(builder, "bus", "B", "08:08:00", PickupDropOffType.REGULAR, PickupDropOffType.REGULAR);
        addStopTime(builder, "bus", "X", "08:10:00", PickupDropOffType.REGULAR, PickupDropOffType.REGULAR);
        addStopTime(builder, "bus", "H", "08:15:00", PickupDropOffType.REGULAR, PickupDropOffType.NOT_AVAILABLE);
        addTrip(builder, "onward", "H", "08:20:00", "C", "08:30:00");
        builder.addTransfer("H", "H", null, null, "bus", "onward", TransferType.IN_SEAT, null);
        setUp(builder);
        ServiceDayTime eight = ServiceDayTime.parse("08:00:00");
        ServiceDayTime tenPast = ServiceDayTime.parse("08:10:00");
        ServiceDayTime quarterPast = ServiceDayTime.parse("08:15:00");
        tripUpdates.add(new TripUpdate("bus", DAY, false,
                List.of(new StopTimeUpdate(eight, eight, false), new StopTimeUpdate(tenPast, tenPast, false),
                        new StopTimeUpdate(tenPast, tenPast, false), new StopTimeUpdate(tenPast, tenPast, false),
                        new StopTimeUpdate(quarterPast, quarterPast, false))));
        service = service.withRealtime();

        Connection connection = connection("X", "C", at(8, 10));
        PublicTransitLeg ride = (PublicTransitLeg) connection.getLegs().getFirst();

        assertThat(ride.getTrip().getId()).isEqualTo("bus");
        assertThat(ride.getDeparture().getDepartureTime()).isEqualTo(at(8, 10));
        assertThat(ride.getDeparture().getExpectedDepartureTime()).contains(at(8, 10));
        assertThat(connection.getArrivalTime()).isEqualTo(at(8, 30));
    }

    @Test
    void tripWithTheIdOfTheRealtimeTripOfAnother_leavesTheUpdatesOfTheOtherAsTheyAre() throws Exception {
        String realtimeId = "first@realtime:" + DAY;
        GtfsScheduleBuilder builder = scheduleBuilder();
        addTrip(builder, "first", "A", "10:00:00", "B", "10:10:00", "C", "10:20:00");
        addTrip(builder, realtimeId, "A", "10:30:00", "B", "10:40:00", "C", "10:50:00");
        setUp(builder);
        tripUpdates.add(delayed(trip("first"), 0, 5));
        service = service.withRealtime();

        PublicTransitLeg ride = ride(connection("A", "C", at(10, 0)));
        assertThat(ride.getTrip().getId()).isEqualTo("first");
        assertThat(ride.getDeparture().getExpectedDepartureTime()).contains(at(10, 5));
        assertThat(ride(connection("A", "C", at(10, 6))).getTrip().getId()).isEqualTo(realtimeId);
        assertThat(service.getTripById(realtimeId, DAY).isRealtime()).isFalse();
    }

    @Test
    void stopTimesOfAStop_areThoseExpectedInTheWindow() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 20));
        service = service.withRealtime();
        Stop stop = service.getStopById("A");

        List<StopTime> beforeDelay = service.getStopTimes(stop, at(9, 55), at(10, 5), TimeType.DEPARTURE,
                StopScope.STRICT, RealtimeMode.REALTIME);
        List<StopTime> afterDelay = service.getStopTimes(stop, at(10, 15), at(10, 35), TimeType.DEPARTURE,
                StopScope.STRICT, RealtimeMode.REALTIME);

        assertThat(beforeDelay).isEmpty();
        assertThat(afterDelay).extracting(StopTime::getDepartureTime).containsExactly(at(10, 0), at(10, 30));
        assertThat(afterDelay).extracting(stopTime -> stopTime.getExpectedDepartureTime().orElse(null))
                .containsExactly(at(10, 20), null);
    }

    @Test
    void stopTimesOfAStop_areInTheOrderOfTheirExpectedTimes() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 40));
        service = service.withRealtime();

        List<StopTime> departures = service.getStopTimes(service.getStopById("A"), at(10, 0), at(11, 0),
                TimeType.DEPARTURE, StopScope.STRICT, RealtimeMode.REALTIME);

        assertThat(departures).extracting(stopTime -> stopTime.getTrip().getId()).containsExactly("second", "first");
    }

    @Test
    void stopTimesOfAStop_withRealtimeModeScheduled_areThoseScheduledInTheWindow() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 20));
        tripUpdates.add(TripUpdate.canceled("second", DAY));
        service = service.withRealtime();

        List<StopTime> departures = service.getStopTimes(service.getStopById("A"), at(9, 55), at(10, 35),
                TimeType.DEPARTURE, StopScope.STRICT, RealtimeMode.SCHEDULED);

        assertThat(departures).extracting(StopTime::getDepartureTime).containsExactly(at(10, 0), at(10, 30));
        assertThat(departures).allSatisfy(stopTime -> {
            assertThat(stopTime.getExpectedDepartureTime()).isEmpty();
            assertThat(stopTime.getTrip().isRealtime()).isFalse();
            assertThat(stopTime.getTrip().isCanceled()).isFalse();
        });
    }

    @Test
    void connection_withRealtimeModeScheduled_isRoutedAsScheduled() throws Exception {
        tripUpdates.add(TripUpdate.canceled("first", DAY));
        tripUpdates.add(delayed(trip("second"), 0, 5));
        service = service.withRealtime();

        Connection connection = connection("A", "C", at(10, 0), TimeType.DEPARTURE, RealtimeMode.SCHEDULED);
        PublicTransitLeg ride = ride(connection);

        assertThat(ride.getTrip().getId()).isEqualTo("first");
        assertThat(ride.getTrip().isRealtime()).isFalse();
        assertThat(ride.getDeparture().getExpectedDepartureTime()).isEmpty();
        assertThat(connection.getExpectedDepartureTime()).isEmpty();
        assertThat(connection.getExpectedArrivalTime()).isEmpty();
        // the same day with the realtime update, whose stop times the router keeps apart
        assertThat(ride(connection("A", "C", at(10, 0))).getTrip().getId()).isEqualTo("second");
        Connection scheduled = connection("A", "C", at(10, 25), TimeType.DEPARTURE, RealtimeMode.SCHEDULED);
        PublicTransitLeg scheduledRide = ride(scheduled);
        assertThat(scheduledRide.getDeparture().getDepartureTime()).isEqualTo(at(10, 30));
        assertThat(scheduledRide.getDeparture().getExpectedDepartureTime()).isEmpty();
    }

    @Test
    void connection_withRealtimeWithoutUpdate_isRoutedAsScheduled() throws Exception {
        Connection connection = connection("A", "C", at(10, 0));

        assertThat(ride(connection).getTrip().getId()).isEqualTo("first");
        assertThat(connection.getExpectedDepartureTime()).isEmpty();
        assertThat(service.getRealtimeUpdatedAt()).isEmpty();
    }

    @Test
    void isoline_givesTheExpectedTimesOfTheConnectionToAStop() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 5));
        service = service.withRealtime();

        Map<Stop, Connection> isolines = service.getIsolines(service.getStopById("A"), at(10, 0), TimeType.DEPARTURE,
                ConnectionQueryConfig.builder().build());
        Connection toC = isolines.get(service.getStopById("C"));

        assertThat(toC.getArrivalTime()).isEqualTo(at(10, 20));
        assertThat(toC.getExpectedArrivalTime()).contains(at(10, 25));
        // the stops are in the order they are reached as expected
        assertThat(isolines.keySet()).extracting(Stop::getId).containsExactly("B", "C");
    }

    @Test
    void updateExpectingTheSchedule_givesTheTripAsRealtime_atItsScheduledTimes() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 0));
        service = service.withRealtime();

        PublicTransitLeg ride = ride(connection("A", "C", at(10, 0)));

        assertThat(ride.getTrip().isRealtime()).isTrue();
        assertThat(ride.getDeparture().getDepartureTime()).isEqualTo(at(10, 0));
        assertThat(ride.getDeparture().getExpectedDepartureTime()).contains(at(10, 0));
        assertThat(ride.getArrival().getArrivalTime()).isEqualTo(at(10, 20));
        assertThat(ride.getArrival().getExpectedArrivalTime()).contains(at(10, 20));
    }

    @Test
    void laterUpdate_replacesTheUpdateBefore() throws Exception {
        tripUpdates.add(TripUpdate.canceled("first", DAY));
        RaptorService canceled = service.withRealtime();
        tripUpdates.clear();
        timestamp = TIMESTAMP.plusSeconds(60);
        service = canceled.withRealtime();

        PublicTransitLeg ride = ride(connection("A", "C", at(10, 0)));

        assertThat(ride.getTrip().getId()).isEqualTo("first");
        assertThat(ride.getTrip().isRealtime()).isFalse();
        assertThat(canceled.getTripById("first", DAY).isCanceled()).isTrue();
    }

    @Test
    void updateNotNewer_leavesTheService() throws Exception {
        tripUpdates.add(TripUpdate.canceled("first", DAY));
        RaptorService canceled = service.withRealtime();
        tripUpdates.clear();

        assertThat(canceled.withRealtime()).isSameAs(canceled);
    }

    @Test
    void newerUpdateChangingTheTripsAsBefore_keepsTheRealtimeLayer() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 5));
        RaptorService before = service.withRealtime();
        tripUpdates.add(delayed(trip("second"), 0, 0));
        timestamp = TIMESTAMP.plusSeconds(60);

        service = before.withRealtime();

        assertThat(service.getRaptorRouter()).isSameAs(before.getRaptorRouter());
        assertThat(service.getRealtimeLayer()).isSameAs(before.getRealtimeLayer());
        assertThat(service.getRealtimeUpdatedAt()).contains(timestamp);
        assertThat(service.getTripById("second", DAY).isRealtime()).isTrue();
        assertThat(ride(connection("A", "C", at(10, 0))).getDeparture().getExpectedDepartureTime()).contains(at(10, 5));
    }

    /**
     * An update telling the time of a stop the update before had no data for, as scheduled, runs the trips as before:
     * the layer is kept, and the stop has its expected time.
     */
    @Test
    void newerUpdateTellingTheScheduledTimeOfAStopWithoutData_keepsTheRealtimeLayer() throws Exception {
        tripUpdates.add(lateUpToC(true));
        RaptorService before = service.withRealtime();
        tripUpdates.clear();
        tripUpdates.add(lateUpToC(false));
        timestamp = TIMESTAMP.plusSeconds(60);

        service = before.withRealtime();

        assertThat(service.getRealtimeLayer()).isSameAs(before.getRealtimeLayer());
        StopTime beforeC = before.getTripById("first", DAY).getStopTimes().getLast();
        StopTime c = service.getTripById("first", DAY).getStopTimes().getLast();
        assertThat(beforeC.getExpectedArrivalTime()).isEmpty();
        assertThat(c.getExpectedArrivalTime()).contains(at(10, 20));
    }

    @Test
    void newerUpdateChangingAnotherTrip_buildsTheRealtimeLayerAnew_overTheSameRouter() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 5));
        RaptorService before = service.withRealtime();
        tripUpdates.add(delayed(trip("second"), 0, 5));
        timestamp = TIMESTAMP.plusSeconds(60);

        service = before.withRealtime();

        assertThat(service.getRaptorRouter()).isSameAs(before.getRaptorRouter());
        assertThat(service.getRealtimeLayer()).isNotSameAs(before.getRealtimeLayer());
        assertThat(ride(connection("A", "C", at(10, 25))).getDeparture().getExpectedDepartureTime()).contains(
                at(10, 35));
    }

    @Test
    void tripWithoutUpdate_isNotActiveWhereItDoesNotRun() {
        assertThatThrownBy(() -> service.getTripById("first", DAY.plusDays(30))).isInstanceOf(
                TripNotActiveException.class);
    }

    @Test
    void serviceWithoutRealtimeRepository_refusesARealtimeUpdate() throws IOException, InterruptedException {
        PublicTransitService scheduleOnly = new RaptorServiceInitializer(
                ServiceConfig.builder().timetableRepository(() -> schedule).build()).get();

        assertThat(scheduleOnly.getRealtimeUpdatedAt()).isEmpty();
        assertThatThrownBy(scheduleOnly::withRealtime).isInstanceOf(IllegalStateException.class);
    }

    /**
     * A transfer rule of a trip applies to its realtime trip: a transfer that is not possible stays so when the trip is
     * delayed.
     */
    @Test
    void transferRuleOfADelayedTrip_appliesToItsRealtimeTrip() throws Exception {
        GtfsScheduleBuilder builder = scheduleBuilder();
        addTrip(builder, "feeder", "A", "10:00:00", "B", "10:10:00");
        addTrip(builder, "refused", "B", "10:20:00", "C", "10:30:00");
        addTrip(builder, "later", "B", "10:40:00", "C", "10:50:00");
        builder.addTransfer("B", "B", null, null, "feeder", "refused", TransferType.NOT_POSSIBLE, null);
        setUp(builder);
        tripUpdates.add(delayed(trip("feeder"), 0, 2));
        service = service.withRealtime();

        Connection connection = connection("A", "C", at(10, 0));

        assertThat(connection.getLegs()).filteredOn(PublicTransitLeg.class::isInstance)
                .extracting(leg -> ((PublicTransitLeg) leg).getTrip().getId())
                .containsExactly("feeder", "later");
    }

    /**
     * A transfer rule between two trips applies to their realtime trips on different service days, as to the trips: the
     * feeder arrives after midnight and the refused trip departs on the next service day.
     */
    @Test
    void transferRuleOfDelayedTripsOverMidnight_appliesToTheirRealtimeTrips() throws Exception {
        GtfsScheduleBuilder builder = scheduleBuilder();
        addTrip(builder, "feeder", "A", "23:50:00", "B", "24:10:00");
        addTrip(builder, "refused", "B", "00:20:00", "C", "00:30:00");
        addTrip(builder, "later", "B", "00:40:00", "C", "00:50:00");
        builder.addTransfer("B", "B", null, null, "feeder", "refused", TransferType.NOT_POSSIBLE, null);
        setUp(builder);
        tripUpdates.add(delayed(trip("feeder"), 0, 2));
        tripUpdates.add(delayed(trip("refused"), DAY.plusDays(1), 0, 2));
        service = service.withRealtime();

        Connection connection = connection("A", "C", at(23, 50));

        assertThat(connection.getLegs()).filteredOn(PublicTransitLeg.class::isInstance)
                .extracting(leg -> ((PublicTransitLeg) leg).getTrip().getId())
                .containsExactly("feeder", "later");
    }

    /**
     * The clocks go forward from 02:00 to 03:00 on 29 March 2026: the trip, scheduled to leave at 01:50, is expected 20
     * minutes later, at 03:10, so the connection is scheduled to leave at 01:50 as well, not at 02:50, which the clock
     * did not show.
     */
    @Test
    void connectionExpectedAfterTheClocksGoForward_isScheduledAtTheTimeOnTheClockBefore() throws Exception {
        LocalDate dayBefore = LocalDate.of(2026, Month.MARCH, 28);
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), dayBefore, dayBefore);
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        builder.addStop("C", "C", 47.2, 8.0);
        builder.addRoute("route", "agency", "1", "A - C", RouteType.parse(3));
        addTrip(builder, "night", "A", "25:50:00", "B", "26:00:00", "C", "26:10:00");
        setUp(builder);
        tripUpdates.add(delayed(trip("night"), dayBefore, 0, 20));
        service = service.withRealtime();

        Connection connection = connection("A", "C", OffsetDateTime.parse("2026-03-29T01:45+01:00"));

        // by their text, as isEqualTo of AssertJ compares the instants alone, which the offset after the change keeps
        assertThat(connection.getDepartureTime()).hasToString("2026-03-29T01:50+01:00");
        assertThat(connection.getExpectedDepartureTime()).contains(OffsetDateTime.parse("2026-03-29T03:10+02:00"));
        assertThat(connection.getArrivalTime()).hasToString("2026-03-29T03:10+02:00");
        assertThat(ride(connection).getDeparture().getDepartureTime()).hasToString("2026-03-29T01:50+01:00");
    }

    @Test
    void walkAfterADelayedRide_isShiftedAsTheRide() throws Exception {
        setUpWalkBetweenTrips();
        tripUpdates.add(delayed(trip("feeder"), 0, 3));
        service = service.withRealtime();

        Connection connection = connection("A", "C", at(10, 0));
        Transfer walk = walk(connection);

        assertThat(walk.getDepartureTime()).isEqualTo(at(10, 10));
        assertThat(walk.getExpectedDepartureTime()).contains(at(10, 13));
        assertThat(Duration.between(walk.getDepartureTime(), walk.getArrivalTime())).isEqualTo(
                Duration.between(walk.getExpectedDepartureTime().orElseThrow(),
                        walk.getExpectedArrivalTime().orElseThrow()));
        assertThat(connection.getExpectedDepartureTime()).contains(at(10, 3));
        assertThat(connection.getArrivalTime()).isEqualTo(at(10, 30));
        assertThat(connection.getExpectedArrivalTime()).isEmpty();
    }

    @Test
    void walkAfterARideWithoutUpdate_hasNoExpectedTimes() throws Exception {
        setUpWalkBetweenTrips();
        tripUpdates.add(delayed(trip("connecting"), 0, 3));
        service = service.withRealtime();

        Connection connection = connection("A", "C", at(10, 0));
        Transfer walk = walk(connection);

        assertThat(walk.getDepartureTime()).isEqualTo(at(10, 10));
        assertThat(walk.getExpectedDepartureTime()).isEmpty();
        assertThat(walk.getExpectedArrivalTime()).isEmpty();
        assertThat(connection.getExpectedDepartureTime()).isEmpty();
        assertThat(connection.getExpectedArrivalTime()).contains(at(10, 33));
    }

    @Test
    void walkReachingADelayedRide_isShiftedAsTheRide() throws Exception {
        setUpWalkBetweenTrips();
        tripUpdates.add(delayed(trip("connecting"), 0, 3));
        service = service.withRealtime();

        // routed backward over a time window, the walk reaches the connecting trip as it departs
        List<Connection> connections = service.getConnections(service.getStopById("A"), service.getStopById("C"),
                at(10, 40), TimeType.ARRIVAL, ConnectionQueryConfig.builder().timeWindowDuration(600).build());
        assertThat(connections).hasSize(1);
        Transfer walk = walk(connections.getFirst());

        assertThat(walk.getArrivalTime()).isEqualTo(at(10, 20));
        assertThat(walk.getExpectedArrivalTime()).contains(at(10, 23));
    }

    @Test
    void firstMileToADelayedRide_isShiftedAsTheRide() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 5));
        service = service.withRealtime();

        List<Connection> connections = service.getConnections(new GeoCoordinate(47.002, 8.0), service.getStopById("C"),
                at(9, 55), TimeType.DEPARTURE, ConnectionQueryConfig.builder().build());
        assertThat(connections).hasSize(1);
        Connection connection = connections.getFirst();
        Walk firstMile = (Walk) connection.getLegs().getFirst();

        assertThat(firstMile.getArrivalTime()).isEqualTo(at(10, 0));
        assertThat(firstMile.getExpectedArrivalTime()).contains(at(10, 5));
        assertThat(connection.getDepartureTime()).isEqualTo(firstMile.getDepartureTime());
        assertThat(connection.getExpectedDepartureTime()).isEqualTo(firstMile.getExpectedDepartureTime());
    }

    @Test
    void scheduleVersionAndLoadingTime_areThoseOfTheSchedule() throws Exception {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.setFeedVersion("2026-12-14");
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), DAY.minusDays(7), DAY.plusDays(7));
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        builder.addRoute("route", "agency", "1", "A - B", RouteType.parse(3));
        addTrip(builder, "first", "A", "10:00:00", "B", "10:10:00");
        GtfsSchedule versioned = builder.build();
        Instant before = Instant.now();

        RaptorService versionedService = new RaptorServiceInitializer(ServiceConfig.builder()
                .timetableRepository(() -> versioned)
                .realtimeRepository(_ -> new RealtimeUpdate(TIMESTAMP, List.of(TripUpdate.canceled("first", DAY))))
                .build()).get();

        assertThat(versionedService.getScheduleVersion()).contains("2026-12-14");
        assertThat(versionedService.getScheduleLoadedAt()).isBetween(before, Instant.now());
        assertThat(versionedService.withRealtime().getScheduleLoadedAt()).isEqualTo(
                versionedService.getScheduleLoadedAt());
        assertThat(service.getScheduleVersion()).isEmpty();
    }

    @Test
    void tripOfAnUnknownId_isNotFound() {
        assertThatThrownBy(() -> service.getTripById("unknown", DAY)).isInstanceOf(TripNotFoundException.class);
    }
}
