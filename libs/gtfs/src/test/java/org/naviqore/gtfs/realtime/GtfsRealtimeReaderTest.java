package org.naviqore.gtfs.realtime;

import com.google.transit.realtime.GtfsRealtime;
import com.google.transit.realtime.GtfsRealtime.TripDescriptor.ScheduleRelationship;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.timetable.realtime.RealtimeUpdate;
import org.naviqore.timetable.realtime.StopTimeUpdate;
import org.naviqore.timetable.realtime.TripUpdate;
import org.naviqore.timetable.type.AccessibilityInformation;
import org.naviqore.timetable.type.PickupDropOffType;
import org.naviqore.timetable.type.ServiceDayTime;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The trip updates of a GTFS Realtime feed against a schedule: on which service day, at which times, and which are left
 * out.
 */
class GtfsRealtimeReaderTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Europe/Zurich");
    // a Monday
    private static final LocalDate DAY = LocalDate.of(2026, Month.DECEMBER, 14);
    private static final String START_DATE = "20261214";

    private GtfsSchedule schedule;

    private static GtfsRealtime.TripUpdate.Builder tripUpdate(String tripId) {
        return GtfsRealtime.TripUpdate.newBuilder()
                .setTrip(GtfsRealtime.TripDescriptor.newBuilder().setTripId(tripId).setStartDate(START_DATE));
    }

    private static GtfsRealtime.TripUpdate.Builder tripUpdate(String tripId, ScheduleRelationship relationship) {
        GtfsRealtime.TripUpdate.Builder tripUpdate = tripUpdate(tripId);
        tripUpdate.getTripBuilder().setScheduleRelationship(relationship);
        return tripUpdate;
    }

    private static GtfsRealtime.TripUpdate.StopTimeUpdate.Builder stop(String stopId) {
        return GtfsRealtime.TripUpdate.StopTimeUpdate.newBuilder().setStopId(stopId);
    }

    private static GtfsRealtime.TripUpdate.StopTimeUpdate.Builder skipped(String stopId) {
        return stop(stopId).setScheduleRelationship(
                GtfsRealtime.TripUpdate.StopTimeUpdate.ScheduleRelationship.SKIPPED);
    }

    private static GtfsRealtime.TripUpdate.StopTimeUpdate.Builder noData(String stopId) {
        return stop(stopId).setScheduleRelationship(
                GtfsRealtime.TripUpdate.StopTimeUpdate.ScheduleRelationship.NO_DATA);
    }

    private static GtfsRealtime.TripUpdate.StopTimeEvent delay(int seconds) {
        return GtfsRealtime.TripUpdate.StopTimeEvent.newBuilder().setDelay(seconds).build();
    }

    private static GtfsRealtime.TripUpdate.StopTimeEvent time(LocalDate date, int hour, int minute) {
        long time = date.atTime(hour, minute).atZone(ZONE_ID).toEpochSecond();
        return GtfsRealtime.TripUpdate.StopTimeEvent.newBuilder().setTime(time).build();
    }

    private static GtfsRealtime.FeedMessage feed(GtfsRealtime.FeedHeader.Incrementality incrementality,
                                                 GtfsRealtime.TripUpdate.Builder... tripUpdates) {
        GtfsRealtime.FeedMessage.Builder feed = GtfsRealtime.FeedMessage.newBuilder()
                .setHeader(GtfsRealtime.FeedHeader.newBuilder()
                        .setGtfsRealtimeVersion("2.0")
                        .setIncrementality(incrementality)
                        .setTimestamp(DAY.atTime(10, 5).atZone(ZONE_ID).toEpochSecond()));
        for (int i = 0; i < tripUpdates.length; i++) {
            feed.addEntity(GtfsRealtime.FeedEntity.newBuilder().setId(String.valueOf(i)).setTripUpdate(tripUpdates[i]));
        }
        return feed.build();
    }

    /**
     * The times of an update, as "arrival-departure" at each stop, with an "x" for a skipped stop.
     */
    private static List<String> times(TripUpdate update) {
        return update.stopTimeUpdates().stream().map(GtfsRealtimeReaderTest::times).toList();
    }

    private static String times(StopTimeUpdate stopTimeUpdate) {
        String times = stopTimeUpdate.arrival() + "-" + stopTimeUpdate.departure();
        return stopTimeUpdate.skipped() ? times + "x" : times;
    }

    private static void addTrip(GtfsScheduleBuilder builder, String id, String serviceId, String... stopsAndTimes) {
        builder.addTrip(id, "route", serviceId, "D");
        for (int i = 0; i < stopsAndTimes.length; i += 3) {
            builder.addStopTime(id, stopsAndTimes[i], ServiceDayTime.parse(stopsAndTimes[i + 1]),
                    ServiceDayTime.parse(stopsAndTimes[i + 2]));
        }
    }

    /**
     * Reads a feed whose header names a version of the schedule, unless it is empty, against a schedule of a version.
     */
    private static RealtimeUpdate readVersioned(String feedVersion, String scheduleVersion) {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.setFeedVersion(scheduleVersion);
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), DAY.minusDays(7), DAY.plusDays(7));
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.0, 8.0);
        builder.addRoute("route", "agency", "1", "A - B", RouteType.parse(3));
        addTrip(builder, "trip", "daily", "A", "10:00:00", "10:00:00", "B", "10:10:00", "10:10:00");
        GtfsSchedule versioned = builder.build();
        GtfsRealtime.FeedMessage.Builder feed = feed(GtfsRealtime.FeedHeader.Incrementality.FULL_DATASET,
                tripUpdate("trip", ScheduleRelationship.CANCELED)).toBuilder();
        if (!feedVersion.isEmpty()) {
            feed.getHeaderBuilder().setFeedVersion(feedVersion);
        }
        return new GtfsRealtimeReader().read(feed.build(), versioned);
    }

    private static void addStopTime(GtfsScheduleBuilder builder, String tripId, String stopId, int stopSequence,
                                    String time) {
        ServiceDayTime serviceDayTime = ServiceDayTime.parse(time);
        builder.addStopTime(tripId, stopId, stopSequence, serviceDayTime, serviceDayTime, PickupDropOffType.REGULAR,
                PickupDropOffType.REGULAR);
    }

    @BeforeEach
    void setUp() {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), DAY.minusDays(7), DAY.plusDays(7));
        builder.addCalendar("sunday", EnumSet.of(DayOfWeek.SUNDAY), DAY.minusDays(7), DAY.plusDays(7));
        for (String id : List.of("A", "B", "C", "D")) {
            builder.addStop(id, id, 47.0, 8.0);
        }
        builder.addStop("S", "S", 47.0, 8.0);
        builder.addStop("S1", "S1", 47.0, 8.0, "S", AccessibilityInformation.UNKNOWN);
        builder.addStop("S2", "S2", 47.0, 8.0, "S", AccessibilityInformation.UNKNOWN);
        builder.addRoute("route", "agency", "1", "A - D", RouteType.parse(3));
        addTrip(builder, "trip", "daily", "A", "10:00:00", "10:00:00", "B", "10:10:00", "10:11:00", "C", "10:20:00",
                "10:21:00", "D", "10:30:00", "10:30:00");
        addTrip(builder, "platform", "daily", "A", "10:00:00", "10:00:00", "S1", "10:10:00", "10:10:00");
        // stops at B for six minutes, in which it may make up a delay
        addTrip(builder, "dwell", "daily", "A", "14:01:00", "14:01:00", "B", "14:04:00", "14:10:00", "C", "14:13:00",
                "14:13:00");
        addTrip(builder, "night", "daily", "A", "24:47:00", "24:47:00", "B", "24:57:00", "24:57:00");
        addTrip(builder, "early", "daily", "A", "00:01:00", "00:01:00", "B", "00:11:00", "00:11:00");
        addTrip(builder, "late", "daily", "A", "23:40:00", "23:40:00", "B", "23:55:00", "23:55:00", "C", "24:20:00",
                "24:20:00");
        addTrip(builder, "sunday", "sunday", "A", "10:00:00", "10:00:00", "B", "10:10:00", "10:10:00");
        // calls at A twice, with stop sequences that are not the positions of its stop times
        builder.addTrip("loop", "route", "daily", "A");
        List<String> loop = List.of("A", "10:00:00", "B", "10:10:00", "A", "10:20:00", "C", "10:30:00");
        for (int i = 0; i < loop.size(); i += 2) {
            ServiceDayTime time = ServiceDayTime.parse(loop.get(i + 1));
            builder.addStopTime("loop", loop.get(i), (i / 2 + 1) * 10, time, time, PickupDropOffType.REGULAR,
                    PickupDropOffType.REGULAR);
        }
        // calls at A twice, with a stop sequence too high to keep at its second call
        builder.addTrip("high", "route", "daily", "A");
        List<String> high = List.of("A", "10:00:00", "B", "10:10:00", "A", "10:20:00", "C", "10:30:00");
        for (int i = 0; i < high.size(); i += 2) {
            ServiceDayTime time = ServiceDayTime.parse(high.get(i + 1));
            int stopSequence = i < 4 ? i / 2 + 1 : 70_000 + i / 2;
            builder.addStopTime("high", high.get(i), stopSequence, time, time, PickupDropOffType.REGULAR,
                    PickupDropOffType.REGULAR);
        }
        // calls at A without a stop sequence, as the builder adds a stop time without one, and at B and C with one
        builder.addTrip("mixed", "route", "daily", "C");
        builder.addStopTime("mixed", "A", ServiceDayTime.parse("10:00:00"), ServiceDayTime.parse("10:00:00"));
        addStopTime(builder, "mixed", "B", 25, "10:10:00");
        addStopTime(builder, "mixed", "C", 32, "10:20:00");
        // calls at B and C at the same time, which the file gives in another order than their stop sequences
        builder.addTrip("tied", "route", "daily", "D");
        addStopTime(builder, "tied", "A", 10, "10:00:00");
        addStopTime(builder, "tied", "C", 30, "10:05:00");
        addStopTime(builder, "tied", "B", 20, "10:05:00");
        addStopTime(builder, "tied", "D", 40, "10:11:00");
        schedule = builder.build();
    }

    private RealtimeUpdate read(GtfsRealtime.TripUpdate.Builder... tripUpdates) {
        return new GtfsRealtimeReader().read(feed(GtfsRealtime.FeedHeader.Incrementality.FULL_DATASET, tripUpdates),
                schedule);
    }

    private Optional<TripUpdate> readTrip(GtfsRealtime.TripUpdate.Builder tripUpdate) {
        String tripId = tripUpdate.getTrip().getTripId();
        return read(tripUpdate).getTripUpdates().stream().filter(update -> update.tripId().equals(tripId)).findFirst();
    }

    @Test
    void delayOfAStop_isPropagatedToTheStopsAfterIt_andNotToThoseBefore() {
        TripUpdate update = readTrip(tripUpdate("trip").addStopTimeUpdate(stop("B").setDeparture(delay(120)))).get();

        assertThat(update.serviceDay()).isEqualTo(DAY);
        assertThat(update.canceled()).isFalse();
        assertThat(times(update)).containsExactly("10:00:00-10:00:00", "10:12:00-10:13:00", "10:22:00-10:23:00",
                "10:32:00-10:32:00");
    }

    @Test
    void timeOfAnEvent_givesItsDelay() {
        TripUpdate update = readTrip(
                tripUpdate("trip").addStopTimeUpdate(stop("C").setArrival(time(DAY, 10, 25)))).get();

        assertThat(times(update)).containsExactly("10:00:00-10:00:00", "10:10:00-10:11:00", "10:25:00-10:26:00",
                "10:35:00-10:35:00");
    }

    @Test
    void timeOfAnEvent_onTheDayTheClocksGoForward_givesItsDelay() {
        // the service day of 29 March 2026 starts at 23:00 of the day before, at noon minus 12 hours: night runs at
        // 00:30 on the clock, before the change of time, and day at 10:00, after it
        LocalDate day = LocalDate.of(2026, Month.MARCH, 29);
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), day.minusDays(1), day.plusDays(1));
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.0, 8.0);
        builder.addRoute("route", "agency", "1", "A - B", RouteType.parse(3));
        addTrip(builder, "night", "daily", "A", "01:30:00", "01:30:00", "B", "01:40:00", "01:40:00");
        addTrip(builder, "day", "daily", "A", "10:00:00", "10:00:00", "B", "10:10:00", "10:10:00");
        GtfsRealtime.TripUpdate.Builder night = tripUpdate("night").addStopTimeUpdate(
                stop("B").setArrival(time(day, 0, 45)));
        GtfsRealtime.TripUpdate.Builder dayTrip = tripUpdate("day").addStopTimeUpdate(
                stop("B").setArrival(time(day, 10, 15)));
        night.getTripBuilder().setStartDate("20260329");
        dayTrip.getTripBuilder().setStartDate("20260329");

        GtfsRealtime.FeedMessage feed = feed(GtfsRealtime.FeedHeader.Incrementality.FULL_DATASET, night, dayTrip);
        Map<String, TripUpdate> updates = new GtfsRealtimeReader().read(feed, builder.build())
                .getTripUpdates()
                .stream()
                .collect(Collectors.toMap(TripUpdate::tripId, update -> update));

        assertThat(updates).containsOnlyKeys("night", "day");
        assertThat(times(updates.get("night"))).containsExactly("01:30:00-01:30:00", "01:45:00-01:45:00");
        assertThat(times(updates.get("day"))).containsExactly("10:00:00-10:00:00", "10:15:00-10:15:00");
    }

    @Test
    void skippedStop_passesTheDelayOn() {
        TripUpdate update = readTrip(tripUpdate("trip").addStopTimeUpdate(stop("B").setArrival(delay(120)))
                .addStopTimeUpdate(skipped("C"))).get();

        assertThat(times(update)).containsExactly("10:00:00-10:00:00", "10:12:00-10:13:00", "10:22:00-10:23:00x",
                "10:32:00-10:32:00");
    }

    @Test
    void stopWithoutData_endsThePropagation() {
        TripUpdate update = readTrip(tripUpdate("trip").addStopTimeUpdate(stop("B").setArrival(delay(120)))
                .addStopTimeUpdate(noData("C"))).get();

        assertThat(times(update)).containsExactly("10:00:00-10:00:00", "10:12:00-10:13:00", "10:20:00-10:21:00",
                "10:30:00-10:30:00");
        // the stops before the first update have no data either
        assertThat(update.stopTimeUpdates()).extracting(StopTimeUpdate::noData)
                .containsExactly(true, false, true, true);
    }

    @Test
    void smallerDelayLater_movesThePropagatedTimesBeforeItEarlier() {
        TripUpdate update = readTrip(tripUpdate("trip").addStopTimeUpdate(stop("B").setDeparture(delay(600)))
                .addStopTimeUpdate(stop("D").setArrival(delay(0)))).get();

        // the trip leaves C no later than it arrives at D
        assertThat(times(update)).containsExactly("10:00:00-10:00:00", "10:20:00-10:21:00", "10:30:00-10:30:00",
                "10:30:00-10:30:00");
    }

    /**
     * The departure from B, which the update does not give, takes the delay of the arrival, 14:15, but C is given at
     * 14:13: the trip makes up the delay during its stop at B and leaves at its scheduled time, and C keeps its time.
     */
    @Test
    void departureTakenFromTheArrival_isMadeUpDuringTheStop_beforeATimeGivenAfterIt() {
        TripUpdate update = readTrip(tripUpdate("dwell").addStopTimeUpdate(stop("B").setArrival(time(DAY, 14, 9)))
                .addStopTimeUpdate(stop("C").setArrival(time(DAY, 14, 13)))).get();

        assertThat(times(update)).containsExactly("14:01:00-14:01:00", "14:09:00-14:10:00", "14:13:00-14:13:00");
    }

    /**
     * The departure from B, which the update does not give, takes the delay of the arrival, 14:24, but C is given at
     * 14:21, as the trip shortens its stop at B: it leaves B as it arrives there, and C keeps its times, so that the
     * trip is not offered at C after it left.
     */
    @Test
    void departureTakenFromTheArrival_givesWayToTheTimesGivenAfterIt() {
        GtfsRealtime.TripUpdate.StopTimeUpdate.Builder c = stop("C").setArrival(time(DAY, 14, 21))
                .setDeparture(time(DAY, 14, 21));
        TripUpdate update = readTrip(tripUpdate("dwell").addStopTimeUpdate(stop("B").setArrival(time(DAY, 14, 18)))
                .addStopTimeUpdate(c)).get();

        assertThat(times(update)).containsExactly("14:01:00-14:01:00", "14:18:00-14:18:00", "14:21:00-14:21:00");
    }

    @Test
    void earlyFirstUpdate_movesTheStopsBeforeItEarlier() {
        TripUpdate update = readTrip(tripUpdate("trip").addStopTimeUpdate(stop("B").setArrival(delay(-660)))).get();

        assertThat(times(update)).containsExactly("09:59:00-09:59:00", "09:59:00-10:00:00", "10:09:00-10:10:00",
                "10:19:00-10:19:00");
        // the stop before the first update has no data, but is expected at its moved times, as the trip is routed
        assertThat(update.stopTimeUpdates()).extracting(StopTimeUpdate::noData).containsOnly(false);
    }

    @Test
    void stopWithoutDataBeforeTheLaterTimeOfTheStopBefore_isExpectedAtItsMovedTimes() {
        TripUpdate update = readTrip(tripUpdate("trip").addStopTimeUpdate(stop("B").setDeparture(delay(900)))
                .addStopTimeUpdate(noData("C"))).get();

        // the trip leaves B late and reaches C, without data, as it leaves B
        assertThat(times(update)).containsExactly("10:00:00-10:00:00", "10:25:00-10:26:00", "10:26:00-10:26:00",
                "10:30:00-10:30:00");
        assertThat(update.stopTimeUpdates()).extracting(StopTimeUpdate::noData)
                .containsExactly(true, false, false, true);
    }

    @Test
    void delayOfTheTrip_appliesUpToTheFirstUpdate() {
        TripUpdate update = readTrip(
                tripUpdate("trip").setDelay(60).addStopTimeUpdate(stop("C").setArrival(delay(0)))).get();

        assertThat(times(update)).containsExactly("10:01:00-10:01:00", "10:11:00-10:12:00", "10:20:00-10:21:00",
                "10:30:00-10:30:00");
        assertThat(update.stopTimeUpdates()).extracting(StopTimeUpdate::noData).containsOnly(false);
    }

    /**
     * A stop without data is scheduled, not expected, so it does not move the stops before it earlier: the delay of the
     * trip before it is kept, and the trip reaches it as it leaves the stop before.
     */
    @Test
    void delayOfTheTrip_upToAStopWithoutData_isKept() {
        TripUpdate update = readTrip(tripUpdate("trip").setDelay(660).addStopTimeUpdate(noData("B"))).get();

        assertThat(times(update)).containsExactly("10:11:00-10:11:00", "10:11:00-10:11:00", "10:20:00-10:21:00",
                "10:30:00-10:30:00");
        assertThat(update.stopTimeUpdates()).extracting(StopTimeUpdate::noData)
                .containsExactly(false, false, true, true);
    }

    /**
     * A delay of the trip of a day is of another day at the stop it applies to, though the next update expects the trip
     * on time.
     */
    @Test
    void delayOfTheTripOfADay_leavesTheTripAsScheduled() {
        assertThat(readTrip(
                tripUpdate("trip").setDelay(86_400).addStopTimeUpdate(stop("B").setArrival(delay(0))))).isEmpty();
    }

    @Test
    void otherStopOfTheStation_isTheStopOfAChangedPlatform() {
        TripUpdate update = readTrip(tripUpdate("platform").addStopTimeUpdate(stop("S2").setArrival(delay(60)))).get();

        assertThat(times(update)).containsExactly("10:00:00-10:00:00", "10:11:00-10:11:00");
    }

    @Test
    void stopSequence_tellsTheVisitsOfAStopApart() {
        TripUpdate update = readTrip(tripUpdate("loop").addStopTimeUpdate(skipped("A").setStopSequence(30))).get();

        assertThat(times(update)).containsExactly("10:00:00-10:00:00", "10:10:00-10:10:00", "10:20:00-10:20:00x",
                "10:30:00-10:30:00");
    }

    @Test
    void updateWithAStopSequenceOnly_isOfItsStopTime() {
        TripUpdate update = readTrip(tripUpdate("loop").addStopTimeUpdate(
                GtfsRealtime.TripUpdate.StopTimeUpdate.newBuilder().setStopSequence(20).setArrival(delay(60)))).get();

        assertThat(times(update)).containsExactly("10:00:00-10:00:00", "10:11:00-10:11:00", "10:21:00-10:21:00",
                "10:31:00-10:31:00");
    }

    @Test
    void stopSequenceTheTimetableDoesNotKeep_isOfAStopTimeOfTheStopWithoutAnotherStopSequence() {
        TripUpdate update = readTrip(tripUpdate("high").addStopTimeUpdate(skipped("A").setStopSequence(70_002))).get();

        assertThat(times(update)).containsExactly("10:00:00-10:00:00", "10:10:00-10:10:00", "10:20:00-10:20:00x",
                "10:30:00-10:30:00");
    }

    @Test
    void stopSequenceTheTripDoesNotHave_isLeftOut() {
        assertThat(readTrip(
                tripUpdate("loop").addStopTimeUpdate(stop("B").setStopSequence(25).setArrival(delay(60))))).isEmpty();
    }

    @Test
    void stopTheTripDoesNotCallAt_isLeftOut() {
        assertThat(readTrip(tripUpdate("trip").addStopTimeUpdate(stop("S1").setArrival(delay(60))))).isEmpty();
    }

    @Test
    void stopBeforeTheStopOfTheUpdateBefore_isLeftOut() {
        TripUpdate update = readTrip(tripUpdate("trip").addStopTimeUpdate(stop("C").setArrival(delay(60)))
                .addStopTimeUpdate(stop("B").setArrival(delay(600)))).get();

        assertThat(times(update)).containsExactly("10:00:00-10:00:00", "10:10:00-10:11:00", "10:21:00-10:22:00",
                "10:31:00-10:31:00");
    }

    @Test
    void canceledTrip_isCanceled() {
        assertThat(readTrip(tripUpdate("trip", ScheduleRelationship.CANCELED))).hasValueSatisfying(update -> {
            assertThat(update.canceled()).isTrue();
            assertThat(update.deleted()).isFalse();
        });
    }

    @Test
    void deletedTrip_isCanceledAndDeleted() {
        assertThat(readTrip(tripUpdate("trip", ScheduleRelationship.DELETED))).hasValueSatisfying(update -> {
            assertThat(update.canceled()).isTrue();
            assertThat(update.deleted()).isTrue();
        });
    }

    @Test
    void addedOrNewTrip_isLeftOut() {
        // the deprecated ADDED by its number
        GtfsRealtime.TripUpdate.Builder added = tripUpdate("trip");
        added.getTripBuilder().setScheduleRelationship(ScheduleRelationship.forNumber(1));

        assertThat(readTrip(added.addStopTimeUpdate(stop("B").setArrival(delay(60))))).isEmpty();
        assertThat(readTrip(tripUpdate("trip", ScheduleRelationship.NEW).addStopTimeUpdate(
                stop("B").setArrival(delay(60))))).isEmpty();
    }

    @Test
    void unknownTrip_isLeftOut() {
        RealtimeUpdate update = read(tripUpdate("unknown").addStopTimeUpdate(stop("B").setArrival(delay(60))),
                tripUpdate("trip", ScheduleRelationship.CANCELED));

        assertThat(update.getTripUpdates()).extracting(TripUpdate::tripId).containsExactly("trip");
    }

    @Test
    void startTimeADayBeforeTheDeparture_isOfTheServiceDayBefore() {
        GtfsRealtime.TripUpdate.Builder tripUpdate = tripUpdate("night").addStopTimeUpdate(
                stop("B").setArrival(delay(60)));
        // the calendar date of the start and its time of day, as some feeds give them
        tripUpdate.getTripBuilder().setStartDate("20261215").setStartTime("00:47:00");

        assertThat(readTrip(tripUpdate)).hasValueSatisfying(update -> assertThat(update.serviceDay()).isEqualTo(DAY));
    }

    @Test
    void startTimeOfTheDeparture_isOfTheStartDate() {
        GtfsRealtime.TripUpdate.Builder tripUpdate = tripUpdate("night").addStopTimeUpdate(
                stop("B").setArrival(delay(60)));
        tripUpdate.getTripBuilder().setStartTime("24:47:00");

        assertThat(readTrip(tripUpdate)).hasValueSatisfying(update -> assertThat(update.serviceDay()).isEqualTo(DAY));
    }

    @Test
    void startTimeOfAnotherDeparture_isLeftOut() {
        GtfsRealtime.TripUpdate.Builder tripUpdate = tripUpdate("trip").addStopTimeUpdate(
                stop("B").setArrival(delay(60)));
        tripUpdate.getTripBuilder().setStartTime("10:05:00");

        assertThat(readTrip(tripUpdate)).isEmpty();
    }

    @Test
    void startDateTheTripDoesNotRunOn_isLeftOut() {
        assertThat(readTrip(tripUpdate("sunday").addStopTimeUpdate(stop("B").setArrival(delay(60))))).isEmpty();
    }

    @Test
    void withoutStartDateAndTimes_theServiceDayIsTheOneClosestToTheFeed() {
        GtfsRealtime.TripUpdate.Builder tripUpdate = tripUpdate("trip").addStopTimeUpdate(
                stop("B").setArrival(delay(60)));
        tripUpdate.getTripBuilder().clearStartDate();

        assertThat(readTrip(tripUpdate)).hasValueSatisfying(update -> assertThat(update.serviceDay()).isEqualTo(DAY));
    }

    /**
     * The feed is of 10:05, when the trip of the day ran ten hours before and that of the next day runs 14 hours later,
     * but the update expects the trip a minute late the next day.
     */
    @Test
    void withoutStartDate_theServiceDayIsTheOneClosestToTheFirstTimeOfTheUpdate() {
        GtfsRealtime.TripUpdate.Builder tripUpdate = tripUpdate("early").addStopTimeUpdate(
                stop("B").setArrival(time(DAY.plusDays(1), 0, 12)));
        tripUpdate.getTripBuilder().clearStartDate();

        assertThat(readTrip(tripUpdate)).hasValueSatisfying(update -> {
            assertThat(update.serviceDay()).isEqualTo(DAY.plusDays(1));
            assertThat(times(update)).containsExactly("00:01:00-00:01:00", "00:12:00-00:12:00");
        });
    }

    @Test
    void laterUpdateOfATrip_replacesTheEarlierOne() {
        RealtimeUpdate update = read(
                tripUpdate("trip").setTimestamp(2).addStopTimeUpdate(stop("B").setArrival(delay(60))),
                tripUpdate("trip", ScheduleRelationship.CANCELED).setTimestamp(1));

        assertThat(update.getTripUpdate("trip", DAY)).hasValueSatisfying(
                tripUpdate -> assertThat(tripUpdate.canceled()).isFalse());
    }

    @Test
    void timeShortlyBeforeTheServiceDay_isMovedToItsStart() {
        TripUpdate update = readTrip(tripUpdate("early").addStopTimeUpdate(stop("A").setDeparture(delay(-120)))).get();

        assertThat(times(update)).containsExactly("00:00:00-00:00:00", "00:09:00-00:09:00");
    }

    @Test
    void timeMoreThan15MinutesBeforeTheServiceDay_leavesTheTripAsScheduled() {
        TripUpdate update = readTrip(tripUpdate("early").addStopTimeUpdate(stop("A").setDeparture(delay(-960)))
                .addStopTimeUpdate(stop("B").setArrival(delay(0)))).get();
        assertThat(times(update)).containsExactly("00:00:00-00:00:00", "00:11:00-00:11:00");

        assertThat(readTrip(tripUpdate("early").addStopTimeUpdate(stop("A").setDeparture(delay(-961)))
                .addStopTimeUpdate(stop("B").setArrival(delay(0))))).isEmpty();
        assertThat(readTrip(tripUpdate("early").addStopTimeUpdate(stop("A").setDeparture(delay(-36_000))))).isEmpty();
        // the time 0, of 1970, as a broken feed may give
        assertThat(readTrip(tripUpdate("early").addStopTimeUpdate(
                stop("A").setDeparture(GtfsRealtime.TripUpdate.StopTimeEvent.newBuilder().setTime(0))))).isEmpty();
    }

    /**
     * The updates have the start date of the day after the trips they mean, which are on their way after midnight, so
     * their times are a day before those of the trips on the start date: of a trip leaving at 23:40 before the start of
     * the service day, of one leaving at 24:47 half a day before its scheduled time.
     */
    @Test
    void startDateADayLate_withTheTimesOfTheTripOfTheDayBefore_leavesTheTripAsScheduled() {
        GtfsRealtime.TripUpdate.Builder late = tripUpdate("late").addStopTimeUpdate(
                        stop("A").setDeparture(time(DAY, 23, 42)))
                .addStopTimeUpdate(stop("B").setArrival(time(DAY, 23, 57)))
                .addStopTimeUpdate(stop("C").setArrival(time(DAY.plusDays(1), 0, 22)));
        late.getTripBuilder().setStartDate("20261215");
        GtfsRealtime.TripUpdate.Builder night = tripUpdate("night").addStopTimeUpdate(
                stop("A").setDeparture(time(DAY.plusDays(1), 0, 48)));
        night.getTripBuilder().setStartDate("20261215");

        assertThat(readTrip(late)).isEmpty();
        assertThat(readTrip(night)).isEmpty();
    }

    /**
     * The updates have the start date of the day before the trips they mean, as a producer may give the date in UTC, so
     * their times are a day after those of the trips on the start date.
     */
    @Test
    void startDateADayEarly_withTheTimesOfTheTripOfTheDayAfter_leavesTheTripAsScheduled() {
        GtfsRealtime.TripUpdate.Builder trip = tripUpdate("trip").addStopTimeUpdate(
                stop("A").setDeparture(time(DAY, 10, 5)));
        trip.getTripBuilder().setStartDate("20261213");
        GtfsRealtime.TripUpdate.Builder early = tripUpdate("early").addStopTimeUpdate(
                stop("A").setDeparture(time(DAY, 0, 3)));
        early.getTripBuilder().setStartDate("20261213");

        assertThat(readTrip(trip)).isEmpty();
        assertThat(readTrip(early)).isEmpty();
    }

    @Test
    void delayOfHalfADay_isApplied_andALongerOneLeavesTheTripAsScheduled() {
        TripUpdate update = readTrip(tripUpdate("trip").addStopTimeUpdate(stop("D").setArrival(delay(43_200)))).get();
        assertThat(times(update)).endsWith("22:30:00-22:30:00");

        assertThat(readTrip(tripUpdate("trip").addStopTimeUpdate(stop("D").setArrival(delay(43_201))))).isEmpty();
    }

    @Test
    void feedOfAnotherVersionOfTheSchedule_isRefused() {
        assertThatThrownBy(() -> readVersioned("2", "1")).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("The feed refers to version '2' of the GTFS schedule, but the timetable is version '1'.");
    }

    @Test
    void feedOfTheVersionOfTheSchedule_orWithoutOne_isRead() {
        assertThat(readVersioned("1", "1").getTripUpdates()).hasSize(1);
        assertThat(readVersioned("", "1").getTripUpdates()).hasSize(1);
    }

    @Test
    void feedWithoutTheTimeOfItsHeader_isRefused() {
        GtfsRealtime.FeedMessage.Builder feed = feed(GtfsRealtime.FeedHeader.Incrementality.FULL_DATASET).toBuilder();
        feed.getHeaderBuilder().clearTimestamp();

        assertThatThrownBy(() -> new GtfsRealtimeReader().read(feed.build(), schedule)).isInstanceOf(
                        IllegalArgumentException.class)
                .hasMessage("The feed does not tell the time it was created at in its header.");
    }

    @Test
    void stopSequenceOfAnUpdate_isFoundAfterAStopTimeWithoutOne() {
        TripUpdate update = readTrip(tripUpdate("mixed").addStopTimeUpdate(
                GtfsRealtime.TripUpdate.StopTimeUpdate.newBuilder()
                        .setStopSequence(25)
                        .setScheduleRelationship(
                                GtfsRealtime.TripUpdate.StopTimeUpdate.ScheduleRelationship.SKIPPED))).get();

        assertThat(times(update)).containsExactly("10:00:00-10:00:00", "10:10:00-10:10:00x", "10:20:00-10:20:00");
    }

    @Test
    void stopTimesAtTheSameTime_areInTheOrderOfTheirStopSequences_andUpdatedSo() {
        GtfsRealtime.TripUpdate.Builder tripUpdate = tripUpdate("tied").addStopTimeUpdate(
                        GtfsRealtime.TripUpdate.StopTimeUpdate.newBuilder().setStopSequence(20).setArrival(delay(60)))
                .addStopTimeUpdate(GtfsRealtime.TripUpdate.StopTimeUpdate.newBuilder()
                        .setStopSequence(30)
                        .setScheduleRelationship(GtfsRealtime.TripUpdate.StopTimeUpdate.ScheduleRelationship.SKIPPED));

        TripUpdate update = readTrip(tripUpdate).get();

        assertThat(schedule.getTrips().get("tied").getStopTimes()).extracting(stopTime -> stopTime.stop().getId())
                .containsExactly("A", "B", "C", "D");
        assertThat(update.stopTimeUpdates()).extracting(StopTimeUpdate::skipped)
                .containsExactly(false, false, true, false);
    }

    /**
     * The time of a feed in milliseconds or nanoseconds rather than in seconds, or past the range of a long, which the
     * unsigned time of a feed may be, is out of range.
     */
    @ParameterizedTest
    @ValueSource(longs = {1_000, 1_000_000_000, -1})
    void feedOfATimeOutOfRange_isRefused(long factor) {
        GtfsRealtime.FeedMessage.Builder feed = feed(GtfsRealtime.FeedHeader.Incrementality.FULL_DATASET).toBuilder();
        feed.getHeaderBuilder().setTimestamp(DAY.atStartOfDay(ZONE_ID).toEpochSecond() * factor);

        assertThatThrownBy(() -> new GtfsRealtimeReader().read(feed.build(), schedule)).isInstanceOf(
                        IllegalArgumentException.class)
                .hasMessageStartingWith("The time the feed was created at is out of range");
    }

    /**
     * Without a start date, the first time of an update tells its service day, but not if it is days from the time of
     * the feed: the time 0, or a time in milliseconds or nanoseconds rather than in seconds.
     */
    @ParameterizedTest
    @ValueSource(longs = {0, 1_797_000_000_000L, 1_797_000_000_000_000_000L})
    void withoutStartDate_aTimeDaysFromTheFeed_leavesTheTripAsScheduled(long time) {
        GtfsRealtime.TripUpdate.Builder tripUpdate = tripUpdate("trip").addStopTimeUpdate(
                stop("B").setArrival(GtfsRealtime.TripUpdate.StopTimeEvent.newBuilder().setTime(time)));
        tripUpdate.getTripBuilder().clearStartDate();

        assertThat(readTrip(tripUpdate)).isEmpty();
    }

    @Test
    void differentialFeed_isRefused() {
        GtfsRealtime.FeedMessage feed = feed(GtfsRealtime.FeedHeader.Incrementality.DIFFERENTIAL);

        assertThatThrownBy(() -> new GtfsRealtimeReader().read(feed, schedule)).isInstanceOf(
                IllegalArgumentException.class);
    }

    @Test
    void feedInItsProtocolBufferFormat_isRead() throws IOException {
        byte[] bytes = feed(GtfsRealtime.FeedHeader.Incrementality.FULL_DATASET,
                tripUpdate("trip", ScheduleRelationship.CANCELED)).toByteArray();

        RealtimeUpdate update = new GtfsRealtimeReader().read(new ByteArrayInputStream(bytes), schedule);

        assertThat(update.getTimestamp()).isEqualTo(DAY.atTime(10, 5).atZone(ZONE_ID).toInstant());
        assertThat(update.getTripUpdate("trip", DAY)).isPresent();
    }
}
