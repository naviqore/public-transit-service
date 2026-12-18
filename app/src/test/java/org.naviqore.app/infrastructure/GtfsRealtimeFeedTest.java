package org.naviqore.app.infrastructure;

import com.google.transit.realtime.GtfsRealtime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.naviqore.gtfs.realtime.GtfsRealtimeReader;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.realtime.RealtimeUpdate;
import org.naviqore.timetable.realtime.TripUpdate;
import org.naviqore.timetable.type.ServiceDayTime;

import java.io.IOException;
import java.io.InputStream;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GtfsRealtimeFeedTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Europe/Zurich");
    private static final LocalDate DAY = LocalDate.of(2026, Month.DECEMBER, 14);
    private static final Instant CREATED_AT = DAY.atTime(9, 0).atZone(ZONE_ID).toInstant();

    private final Deque<Object> fetched = new ArrayDeque<>();
    private final List<Instant> parsedFeeds = new ArrayList<>();
    // the feeds whose trip updates were read, by the time they were created at
    private final List<Instant> readFeeds = new ArrayList<>();
    private final GtfsRealtimeFeed feed = new GtfsRealtimeFeed(new GtfsRealtimeReader() {
        @Override
        public Feed parse(InputStream feed) throws IOException {
            Feed parsed = super.parse(feed);
            parsedFeeds.add(parsed.getTimestamp());
            return parsed;
        }

        @Override
        public RealtimeUpdate read(Feed feed, Timetable timetable) {
            readFeeds.add(feed.getTimestamp());
            return super.read(feed, timetable);
        }
    }) {
        @Override
        protected byte[] fetch() throws IOException {
            Object next = fetched.remove();
            if (next instanceof IOException e) {
                throw e;
            }
            return (byte[]) next;
        }
    };

    private Timetable timetable;

    private static Timetable timetable(String version) {
        GtfsScheduleBuilder builder = GtfsSchedule.builder();
        builder.setFeedVersion(version);
        builder.addAgency("agency", "Agency", "", ZONE_ID);
        builder.addCalendar("daily", EnumSet.allOf(DayOfWeek.class), DAY.minusDays(7), DAY.plusDays(7));
        builder.addStop("A", "A", 47.0, 8.0);
        builder.addStop("B", "B", 47.1, 8.0);
        builder.addRoute("route", "agency", "1", "A - B", RouteType.parse(3));
        builder.addTrip("trip", "route", "daily", "B");
        builder.addStopTime("trip", "A", ServiceDayTime.parse("10:00:00"), ServiceDayTime.parse("10:00:00"));
        builder.addStopTime("trip", "B", ServiceDayTime.parse("10:10:00"), ServiceDayTime.parse("10:10:00"));
        return builder.build();
    }

    private static byte[] feed(Instant createdAt, boolean canceled) {
        return feed("1", createdAt, canceled);
    }

    // a feed of a version of the schedule and the time it was created at, which cancels the trip on the day if asked to
    private static byte[] feed(String version, Instant createdAt, boolean canceled) {
        GtfsRealtime.FeedMessage.Builder feed = GtfsRealtime.FeedMessage.newBuilder()
                .setHeader(GtfsRealtime.FeedHeader.newBuilder()
                        .setGtfsRealtimeVersion("2.0")
                        .setIncrementality(GtfsRealtime.FeedHeader.Incrementality.FULL_DATASET)
                        .setFeedVersion(version)
                        .setTimestamp(createdAt.getEpochSecond()));
        if (canceled) {
            feed.addEntity(GtfsRealtime.FeedEntity.newBuilder()
                    .setId("1")
                    .setTripUpdate(GtfsRealtime.TripUpdate.newBuilder()
                            .setTrip(GtfsRealtime.TripDescriptor.newBuilder()
                                    .setTripId("trip")
                                    .setStartDate("20261214")
                                    .setScheduleRelationship(
                                            GtfsRealtime.TripDescriptor.ScheduleRelationship.CANCELED))));
        }
        return feed.build().toByteArray();
    }

    private static boolean cancels(RealtimeUpdate update) {
        return update.getTripUpdates().stream().anyMatch(TripUpdate::canceled);
    }

    @BeforeEach
    void setUp() throws Exception {
        timetable = timetable("1");
        fetched.add(feed(CREATED_AT, true));
        assertThat(cancels(feed.get(timetable))).isTrue();
    }

    @Test
    void olderFeed_givesWayToTheNewestFeedReadBefore_alsoForTheTimetableOfAnUpdateOfTheStaticFeed() throws Exception {
        fetched.add(feed(CREATED_AT.minusSeconds(30), false));
        fetched.add(feed(CREATED_AT.minusSeconds(30), false));

        RealtimeUpdate update = feed.get(timetable);
        RealtimeUpdate updateOfTheNewTimetable = feed.get(timetable("1"));

        assertThat(update.getTimestamp()).isEqualTo(CREATED_AT);
        assertThat(cancels(update)).isTrue();
        assertThat(updateOfTheNewTimetable.getTimestamp()).isEqualTo(CREATED_AT);
        assertThat(cancels(updateOfTheNewTimetable)).isTrue();
    }

    @Test
    void feedThatCannotBeRead_givesWayToTheNewestFeedReadBefore() throws Exception {
        fetched.add(new IOException("unreachable"));
        fetched.add(new byte[]{1, 2, 3});

        RealtimeUpdate update = feed.get(timetable("1"));
        RealtimeUpdate updateOfACorruptFeed = feed.get(timetable("1"));

        assertThat(update.getTimestamp()).isEqualTo(CREATED_AT);
        assertThat(cancels(update)).isTrue();
        assertThat(updateOfACorruptFeed.getTimestamp()).isEqualTo(CREATED_AT);
    }

    @Test
    void newerFeed_replacesTheNewestFeedReadBefore() throws Exception {
        fetched.add(feed(CREATED_AT.plusSeconds(30), false));
        fetched.add(feed(CREATED_AT, true));

        RealtimeUpdate update = feed.get(timetable);
        RealtimeUpdate updateOfAnOlderFeed = feed.get(timetable);

        assertThat(update.getTimestamp()).isEqualTo(CREATED_AT.plusSeconds(30));
        assertThat(cancels(update)).isFalse();
        assertThat(updateOfAnOlderFeed).isSameAs(update);
    }

    /**
     * The feed is of the same time as the newest feed read before, but no longer cancels the trip: the newest is read
     * for the timetable of an update of the static feed as well, as the service took it and keeps it.
     */
    @Test
    void feedOfTheSameTime_givesWayToTheNewestFeedReadBefore_alsoForANewTimetable() throws Exception {
        fetched.add(feed(CREATED_AT, false));
        fetched.add(feed(CREATED_AT, false));

        RealtimeUpdate update = feed.get(timetable);
        RealtimeUpdate updateOfTheNewTimetable = feed.get(timetable("1"));

        assertThat(cancels(update)).isTrue();
        assertThat(cancels(updateOfTheNewTimetable)).isTrue();
    }

    @Test
    void sameFeedAgain_isNeitherParsedNorRead_butReadForANewTimetable() throws Exception {
        fetched.add(feed(CREATED_AT, true));
        fetched.add(feed(CREATED_AT, true));

        feed.get(timetable);
        assertThat(parsedFeeds).containsExactly(CREATED_AT);
        assertThat(readFeeds).containsExactly(CREATED_AT);

        assertThat(cancels(feed.get(timetable("1")))).isTrue();
        assertThat(readFeeds).containsExactly(CREATED_AT, CREATED_AT);
    }

    /**
     * Only the feed answered with is read: a feed of the same time or older is parsed to tell its time, but its trip
     * updates are not read.
     */
    @Test
    void feedOfTheSameTimeOrOlder_isParsedButNotRead() throws Exception {
        fetched.add(feed(CREATED_AT, false));
        fetched.add(feed(CREATED_AT.minusSeconds(30), false));

        feed.get(timetable);
        feed.get(timetable);

        assertThat(parsedFeeds).containsExactly(CREATED_AT, CREATED_AT, CREATED_AT.minusSeconds(30));
        assertThat(readFeeds).containsExactly(CREATED_AT);
    }

    /**
     * The realtime feed refers to a new version of the schedule before the static feed is updated to it: the newest
     * feed read before is answered with until the timetable of the new version asks for the newer feed.
     */
    @Test
    void newerFeedOfAnotherVersion_givesWayToTheNewestFeedReadBefore_untilTheTimetableOfThatVersion() throws Exception {
        fetched.add(feed("2", CREATED_AT.plusSeconds(30), false));
        fetched.add(feed("2", CREATED_AT.plusSeconds(30), false));

        RealtimeUpdate update = feed.get(timetable);
        RealtimeUpdate updateOfTheNewTimetable = feed.get(timetable("2"));

        assertThat(update.getTimestamp()).isEqualTo(CREATED_AT);
        assertThat(cancels(update)).isTrue();
        assertThat(updateOfTheNewTimetable.getTimestamp()).isEqualTo(CREATED_AT.plusSeconds(30));
        assertThat(cancels(updateOfTheNewTimetable)).isFalse();
    }

    @Test
    void newestFeedReadBefore_isRefusedForATimetableOfAnotherVersion() {
        fetched.add(feed(CREATED_AT.minusSeconds(30), false));

        assertThatThrownBy(() -> feed.get(timetable("2"))).isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * The first feed of a new version of the schedule is older than the newest feed of the version before, as the clock
     * of that one was ahead, so the newest feed does not fit the new timetable and the older feed replaces it.
     */
    @Test
    void olderFeedOfANewVersion_replacesTheNewestFeedOfTheVersionBefore() throws Exception {
        Timetable newTimetable = timetable("2");
        fetched.add(feed("2", CREATED_AT.minusSeconds(60), false));
        fetched.add(feed("2", CREATED_AT.minusSeconds(90), true));

        RealtimeUpdate update = feed.get(newTimetable);
        RealtimeUpdate updateOfAnOlderFeed = feed.get(newTimetable);

        assertThat(update.getTimestamp()).isEqualTo(CREATED_AT.minusSeconds(60));
        assertThat(cancels(update)).isFalse();
        assertThat(updateOfAnOlderFeed).isSameAs(update);
    }

    @Test
    void feedThatCannotBeRead_withoutAFeedReadBefore_isRefused() {
        GtfsRealtimeFeed unreachable = new GtfsRealtimeFeed() {
            @Override
            protected byte[] fetch() throws IOException {
                throw new IOException("unreachable");
            }
        };

        assertThatThrownBy(() -> unreachable.get(timetable)).isInstanceOf(IOException.class);
    }
}
