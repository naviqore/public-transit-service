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
import org.naviqore.timetable.type.ServiceDayTime;
import org.naviqore.timetable.type.TransferType;

import java.io.IOException;
import java.time.*;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * The service with a realtime update: it routes at the expected times, and answers with the expected and the scheduled
 * times.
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
        List<StopTimeUpdate> stopTimeUpdates = new ArrayList<>();
        for (int i = 0; i < trip.getStopTimes().size(); i++) {
            int shift = i < from ? 0 : minutes * 60;
            org.naviqore.timetable.model.StopTime stopTime = trip.getStopTimes().get(i);
            stopTimeUpdates.add(new StopTimeUpdate(new ServiceDayTime(stopTime.arrival().getTotalSeconds() + shift),
                    new ServiceDayTime(stopTime.departure().getTotalSeconds() + shift), false));
        }
        return new TripUpdate(trip.getId(), DAY, false, stopTimeUpdates);
    }

    @BeforeEach
    void setUp() throws IOException, InterruptedException {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), DAY.minusDays(7), DAY.plusDays(7));
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        builder.addStop("C", "C", 47.2, 8.0);
        builder.addRoute("route", "agency", "1", "A - C", RouteType.parse(3));
        addTrip(builder, "first", "A", "10:00:00", "B", "10:10:00", "C", "10:20:00");
        addTrip(builder, "second", "A", "10:30:00", "B", "10:40:00", "C", "10:50:00");
        schedule = builder.build();

        timestamp = TIMESTAMP;
        tripUpdates = new ArrayList<>();
        service = new RaptorServiceInitializer(ServiceConfig.builder()
                .timetableRepository(() -> schedule)
                .realtimeRepository(_ -> new RealtimeUpdate(timestamp, tripUpdates))
                .build()).get();
    }

    private org.naviqore.timetable.model.Trip trip(String id) {
        return schedule.getTrips().get(id);
    }

    private Connection connection(String from, String to, OffsetDateTime time) throws Exception {
        List<Connection> connections = service.getConnections(service.getStopById(from), service.getStopById(to), time,
                TimeType.DEPARTURE, ConnectionQueryConfig.builder().build());
        assertThat(connections).hasSize(1);
        return connections.getFirst();
    }

    private PublicTransitLeg ride(Connection connection) {
        assertThat(connection.getLegs()).hasSize(1);
        return (PublicTransitLeg) connection.getLegs().getFirst();
    }

    @Test
    void delayedTrip_isRiddenAtItsExpectedTimes_withItsScheduledTimes() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 5));
        service = service.withRealtime();

        PublicTransitLeg ride = ride(connection("A", "C", at(10, 0)));

        assertThat(ride.getTrip().getId()).isEqualTo("first");
        assertThat(ride.getTrip().isRealtime()).isTrue();
        assertThat(ride.getDeparture().getDepartureTime()).isEqualTo(at(10, 5));
        assertThat(ride.getDeparture().getScheduledDepartureTime()).isEqualTo(at(10, 0));
        assertThat(ride.getArrival().getArrivalTime()).isEqualTo(at(10, 25));
        assertThat(ride.getArrival().getScheduledArrivalTime()).isEqualTo(at(10, 20));
        assertThat(service.getRealtimeTimestamp()).contains(TIMESTAMP);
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

        List<StopTime> departures = service.getStopTimes(service.getStopById("A"), at(9, 0), at(11, 0),
                TimeType.DEPARTURE, StopScope.STRICT);
        assertThat(departures).extracting(stopTime -> stopTime.getTrip().getId(),
                        stopTime -> stopTime.getTrip().isCanceled())
                .containsExactly(tuple("first", true), tuple("second", false));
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
    void stopTimesOfAStop_areThoseExpectedInTheWindow() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 20));
        service = service.withRealtime();
        Stop stop = service.getStopById("A");

        List<StopTime> beforeDelay = service.getStopTimes(stop, at(9, 55), at(10, 5), TimeType.DEPARTURE,
                StopScope.STRICT);
        List<StopTime> afterDelay = service.getStopTimes(stop, at(10, 15), at(10, 35), TimeType.DEPARTURE,
                StopScope.STRICT);

        assertThat(beforeDelay).isEmpty();
        assertThat(afterDelay).extracting(StopTime::getDepartureTime).containsExactly(at(10, 20), at(10, 30));
        assertThat(afterDelay).extracting(StopTime::getScheduledDepartureTime).containsExactly(at(10, 0), at(10, 30));
    }

    @Test
    void updateExpectingTheSchedule_givesTheTripAsRealtime_atItsScheduledTimes() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 0));
        service = service.withRealtime();

        PublicTransitLeg ride = ride(connection("A", "C", at(10, 0)));

        assertThat(ride.getTrip().isRealtime()).isTrue();
        assertThat(ride.getDeparture().getDepartureTime()).isEqualTo(at(10, 0));
        assertThat(ride.getArrival().getArrivalTime()).isEqualTo(at(10, 20));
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
    void newerUpdateChangingTheTripsAsBefore_keepsTheRouter() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 5));
        RaptorService before = service.withRealtime();
        tripUpdates.add(delayed(trip("second"), 0, 0));
        timestamp = TIMESTAMP.plusSeconds(60);

        service = before.withRealtime();

        assertThat(service.getRaptorRouter()).isSameAs(before.getRaptorRouter());
        assertThat(service.getRealtimeTimestamp()).contains(timestamp);
        assertThat(service.getTripById("second", DAY).isRealtime()).isTrue();
        assertThat(ride(connection("A", "C", at(10, 0))).getDeparture().getDepartureTime()).isEqualTo(at(10, 5));
    }

    @Test
    void newerUpdateChangingAnotherTrip_buildsTheRouterAnew() throws Exception {
        tripUpdates.add(delayed(trip("first"), 0, 5));
        RaptorService before = service.withRealtime();
        tripUpdates.add(delayed(trip("second"), 0, 5));
        timestamp = TIMESTAMP.plusSeconds(60);

        service = before.withRealtime();

        assertThat(service.getRaptorRouter()).isNotSameAs(before.getRaptorRouter());
        assertThat(ride(connection("A", "C", at(10, 25))).getDeparture().getDepartureTime()).isEqualTo(at(10, 35));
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

        assertThat(scheduleOnly.getRealtimeTimestamp()).isEmpty();
        assertThatThrownBy(scheduleOnly::withRealtime).isInstanceOf(IllegalStateException.class);
    }

    /**
     * A transfer rule of a trip applies to its realtime trip: a transfer that is not possible stays so when the trip is
     * delayed.
     */
    @Test
    void transferRuleOfADelayedTrip_appliesToItsRealtimeTrip() throws Exception {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), DAY.minusDays(7), DAY.plusDays(7));
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        builder.addStop("C", "C", 47.2, 8.0);
        builder.addRoute("route", "agency", "1", "A - C", RouteType.parse(3));
        addTrip(builder, "feeder", "A", "10:00:00", "B", "10:10:00");
        addTrip(builder, "refused", "B", "10:20:00", "C", "10:30:00");
        addTrip(builder, "later", "B", "10:40:00", "C", "10:50:00");
        builder.addTransfer("B", "B", null, null, "feeder", "refused", TransferType.NOT_POSSIBLE, null);
        schedule = builder.build();
        service = new RaptorServiceInitializer(ServiceConfig.builder()
                .timetableRepository(() -> schedule)
                .realtimeRepository(_ -> new RealtimeUpdate(TIMESTAMP, tripUpdates))
                .build()).get();
        tripUpdates.add(delayed(trip("feeder"), 0, 2));
        service = service.withRealtime();

        Connection connection = connection("A", "C", at(10, 0));

        assertThat(connection.getLegs()).filteredOn(PublicTransitLeg.class::isInstance)
                .extracting(leg -> ((PublicTransitLeg) leg).getTrip().getId())
                .containsExactly("feeder", "later");
    }

    @Test
    void tripOfAnUnknownId_isNotFound() {
        assertThatThrownBy(() -> service.getTripById("unknown", DAY)).isInstanceOf(TripNotFoundException.class);
    }
}
