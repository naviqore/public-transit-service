package org.naviqore.app.infrastructure;

import lombok.RequiredArgsConstructor;
import org.naviqore.gtfs.realtime.GtfsRealtimeReader;
import org.naviqore.service.repo.RealtimeRepository;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.realtime.RealtimeUpdate;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reads the GTFS Realtime feed of trip updates from a file, each time it is asked for the current update, so that a
 * process that writes the file updates the feed.
 */
@RequiredArgsConstructor
public class GtfsRealtimeFile implements RealtimeRepository {

    private final String filePath;

    @Override
    public RealtimeUpdate get(Timetable timetable) throws IOException {
        try (InputStream feed = Files.newInputStream(Path.of(filePath))) {
            return new GtfsRealtimeReader().read(feed, timetable);
        }
    }

}
