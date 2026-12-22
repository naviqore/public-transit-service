package org.naviqore.app.infrastructure;

import lombok.RequiredArgsConstructor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reads the GTFS Realtime feed of trip updates from a file, each time it is asked for the current update, so that a
 * process that writes the file updates the feed.
 */
@RequiredArgsConstructor
public class GtfsRealtimeFile extends GtfsRealtimeFeed {

    private final String filePath;

    @Override
    protected byte[] fetch() throws IOException {
        return Files.readAllBytes(Path.of(filePath));
    }

}
