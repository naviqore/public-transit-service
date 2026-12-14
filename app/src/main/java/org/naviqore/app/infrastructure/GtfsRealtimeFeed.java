package org.naviqore.app.infrastructure;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.naviqore.gtfs.realtime.GtfsRealtimeReader;
import org.naviqore.service.repo.RealtimeRepository;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.realtime.RealtimeUpdate;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.Arrays;

/**
 * A GTFS Realtime feed of trip updates, fetched each time it is asked for the current update, which answers with the
 * newest feed it has read: if the feed is older than that one, such as from a cache, of the same time, or cannot be
 * read, it reads that one instead. A feed is parsed and its time compared first, so that the trip updates are read only
 * of the feed answered with, and a feed of the same bytes as the newest is not parsed at all. An update of the static
 * feed builds a new service with the current realtime update, so the new service keeps the realtime update of the one
 * before; the newest feed is read for its timetable as any feed, so it is refused if it names another version of the
 * schedule, and a feed read for the timetable replaces it, even if older.
 */
@Slf4j
public abstract class GtfsRealtimeFeed implements RealtimeRepository {

    private final GtfsRealtimeReader reader;
    private @Nullable Newest newest;
    // the update the feed answered with last and the timetable it is of, to answer with again for that timetable; it is
    // dropped if the newest feed cannot be read for another timetable, so that the timetable is not kept in memory
    private @Nullable Read lastRead;

    protected GtfsRealtimeFeed() {
        this(new GtfsRealtimeReader());
    }

    // with a reader of its own, to tell which feeds it reads
    GtfsRealtimeFeed(GtfsRealtimeReader reader) {
        this.reader = reader;
    }

    /**
     * Fetches the feed as it is now.
     *
     * @return the feed message, in its protocol buffer format.
     */
    protected abstract byte[] fetch() throws IOException, InterruptedException;

    @Override
    public final synchronized RealtimeUpdate get(Timetable timetable) throws IOException, InterruptedException {
        byte[] bytes;
        GtfsRealtimeReader.Feed feed = null;
        try {
            bytes = fetch();
            // the newest feed again, as from a cache, needs no parsing
            if (newest == null || !Arrays.equals(bytes, newest.bytes())) {
                feed = reader.parse(new ByteArrayInputStream(bytes));
            }
        } catch (IOException | IllegalArgumentException e) {
            if (newest == null) {
                throw e;
            }
            return readNewestInstead(timetable, e);
        }
        if (feed == null) {
            return readNewest(timetable, null);
        }

        // a feed of the same time as the newest is taken as that one, as the service takes the first update of a time
        if (newest != null && !feed.getTimestamp().isAfter(newest.timestamp())) {
            if (feed.getTimestamp().isBefore(newest.timestamp())) {
                String message = """
                        The GTFS Realtime feed of {} is older than the one of {} read before, reading that one \
                        instead""";
                log.info(message, feed.getTimestamp(), newest.timestamp());
            }
            try {
                return readNewest(timetable, null);
            } catch (IOException | IllegalArgumentException e) {
                // such as a feed of the version of the schedule before, whose clock was ahead of that of the new one
                log.warn("The GTFS Realtime feed of {} does not fit the timetable, taking the one of {}",
                        newest.timestamp(), feed.getTimestamp(), e);
                return read(bytes, feed, timetable);
            }
        }

        try {
            return read(bytes, feed, timetable);
        } catch (IllegalArgumentException e) {
            if (newest == null) {
                throw e;
            }
            return readNewestInstead(timetable, e);
        }
    }

    // reads a feed for a timetable and takes it as the newest
    private RealtimeUpdate read(byte[] bytes, GtfsRealtimeReader.Feed feed, Timetable timetable) {
        RealtimeUpdate update = reader.read(feed, timetable);
        newest = new Newest(bytes, feed.getTimestamp());
        lastRead = new Read(timetable, update);
        return update;
    }

    // the update of the newest feed in place of a feed that cannot be fetched or read
    private RealtimeUpdate readNewestInstead(Timetable timetable, Exception cause) throws IOException {
        assert newest != null;
        // without the stack trace, as a feed that cannot be read may fail so on every update
        log.warn("Failed to read the GTFS Realtime feed, reading the newest one read before, of {}: {}",
                newest.timestamp(), cause.toString());
        log.debug("Failed to read the GTFS Realtime feed", cause);
        return readNewest(timetable, cause);
    }

    // the update of the newest feed for a timetable, which reads the feed again for a timetable it was not read for
    private RealtimeUpdate readNewest(Timetable timetable, @Nullable Exception cause) throws IOException {
        assert newest != null;
        if (lastRead != null && lastRead.timetable().equals(timetable)) {
            return lastRead.update();
        }

        lastRead = null;
        try {
            lastRead = new Read(timetable, reader.read(new ByteArrayInputStream(newest.bytes()), timetable));
        } catch (IOException | IllegalArgumentException e) {
            if (cause != null) {
                e.addSuppressed(cause);
            }
            throw e;
        }
        return lastRead.update();
    }

    private record Newest(byte[] bytes, Instant timestamp) {
    }

    private record Read(Timetable timetable, RealtimeUpdate update) {
    }

}
