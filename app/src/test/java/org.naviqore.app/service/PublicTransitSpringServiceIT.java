package org.naviqore.app.service;

import com.google.transit.realtime.GtfsRealtime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.naviqore.app.config.NaviqoreProperties;
import org.naviqore.gtfs.schedule.GtfsScheduleDataset;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PublicTransitSpringServiceIT {

    private static final Instant CREATED_AT = Instant.parse("2026-12-11T08:00:00Z");

    private static PublicTransitSpringService service(Path tempDir,
                                                      GtfsRealtime.FeedHeader.Builder header) throws IOException {
        Path feed = tempDir.resolve("feed.pb");
        try (OutputStream out = Files.newOutputStream(feed)) {
            GtfsRealtime.FeedMessage.newBuilder().setHeader(header).build().writeTo(out);
        }
        NaviqoreProperties properties = new NaviqoreProperties();
        properties.getGtfs()
                .getStaticFeed()
                .setUri(GtfsScheduleDataset.SAMPLE_FEED_1.getZip(tempDir).getAbsolutePath());
        properties.getGtfs().getRealtime().setUri(feed.toString());
        return new PublicTransitSpringService(new ServiceConfigParser(properties), properties);
    }

    private static GtfsRealtime.FeedHeader.Builder header() {
        return GtfsRealtime.FeedHeader.newBuilder()
                .setGtfsRealtimeVersion("2.0")
                .setIncrementality(GtfsRealtime.FeedHeader.Incrementality.FULL_DATASET);
    }

    @Test
    void newService_answersWithTheRealtimeUpdate(@TempDir Path tempDir) throws IOException {
        PublicTransitSpringService service = service(tempDir, header().setTimestamp(CREATED_AT.getEpochSecond()));

        assertEquals(Optional.of(CREATED_AT), service.getRealtimeUpdatedAt());
    }

    @Test
    void newService_withAFeedItCannotRead_answersAsScheduled(@TempDir Path tempDir) throws IOException {
        // a feed without the time it was created at is refused
        PublicTransitSpringService service = service(tempDir, header());

        assertEquals(Optional.empty(), service.getRealtimeUpdatedAt());
    }
}
