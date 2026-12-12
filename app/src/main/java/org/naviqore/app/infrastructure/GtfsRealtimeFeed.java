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

/**
 * A GTFS Realtime feed of trip updates, read each time it is asked for the current update, which answers with the
 * newest feed it has read: if the feed is older than that one, such as from a cache, of the same time, or cannot be
 * read, it reads that one instead. An update of the static feed builds a new service with the current realtime update,
 * so the new service keeps the realtime update of the one before; the newest feed is read for its timetable as any
 * feed, so it is refused if it names another version of the schedule, and a feed read for the timetable replaces it,
 * even if older.
 */
@Slf4j
public abstract class GtfsRealtimeFeed implements RealtimeRepository {

    private @Nullable Newest newest;
    // the update the feed answered with last and the timetable it is of, to answer with again for that timetable; it is
    // dropped if the newest feed cannot be read for another timetable, so that the timetable is not kept in memory
    private @Nullable Read lastRead;

    private static RealtimeUpdate read(byte[] feed, Timetable timetable) throws IOException {
        return new GtfsRealtimeReader().read(new ByteArrayInputStream(feed), timetable);
    }

    /**
     * Fetches the feed as it is now.
     *
     * @return the feed message, in its protocol buffer format.
     */
    protected abstract byte[] fetch() throws IOException, InterruptedException;

    @Override
    public final synchronized RealtimeUpdate get(Timetable timetable) throws IOException, InterruptedException {
        byte[] feed;
        RealtimeUpdate update;
        try {
            feed = fetch();
            update = read(feed, timetable);
        } catch (IOException | IllegalArgumentException e) {
            if (newest == null) {
                throw e;
            }
            // without the stack trace, as a feed that cannot be read may fail so on every update
            log.warn("Failed to read the GTFS Realtime feed, reading the newest one read before, of {}: {}",
                    newest.timestamp(), e.toString());
            log.debug("Failed to read the GTFS Realtime feed", e);
            return readNewest(timetable, e);
        }

        // a feed of the same time as the newest is taken as that one, as the service takes the first update of a time
        if (newest != null && !update.getTimestamp().isAfter(newest.timestamp())) {
            if (update.getTimestamp().isBefore(newest.timestamp())) {
                String message = """
                        The GTFS Realtime feed of {} is older than the one of {} read before, reading that one \
                        instead""";
                log.info(message, update.getTimestamp(), newest.timestamp());
            }
            try {
                return readNewest(timetable, null);
            } catch (IOException | IllegalArgumentException e) {
                // such as a feed of the version of the schedule before, whose clock was ahead of that of the new one
                log.warn("The GTFS Realtime feed of {} does not fit the timetable, taking the one of {}",
                        newest.timestamp(), update.getTimestamp(), e);
            }
        }

        newest = new Newest(feed, update.getTimestamp());
        lastRead = new Read(timetable, update);
        return update;
    }

    // the update of the newest feed for a timetable, which reads the feed again for a timetable it was not read for
    private RealtimeUpdate readNewest(Timetable timetable, @Nullable Exception cause) throws IOException {
        assert newest != null;
        if (lastRead != null && lastRead.timetable().equals(timetable)) {
            return lastRead.update();
        }

        lastRead = null;
        try {
            lastRead = new Read(timetable, read(newest.feed(), timetable));
        } catch (IOException | IllegalArgumentException e) {
            if (cause != null) {
                e.addSuppressed(cause);
            }
            throw e;
        }
        return lastRead.update();
    }

    private record Newest(byte[] feed, Instant timestamp) {
    }

    private record Read(Timetable timetable, RealtimeUpdate update) {
    }

}
