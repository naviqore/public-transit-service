package org.naviqore.app.service;

import com.google.transit.realtime.GtfsRealtime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.naviqore.app.config.NaviqoreProperties;
import org.naviqore.gtfs.schedule.GtfsScheduleDataset;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.service.repo.TimetableRepository;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

class PublicTransitSpringServiceIT {

    private static final Instant CREATED_AT = Instant.parse("2026-12-11T08:00:00Z");
    // a day the trip AB1 of the sample feed runs on
    private static final LocalDate DAY = LocalDate.of(2007, 6, 5);

    private static void write(Path tempDir, GtfsRealtime.FeedMessage.Builder feed) throws IOException {
        try (OutputStream out = Files.newOutputStream(tempDir.resolve("feed.pb"))) {
            feed.build().writeTo(out);
        }
    }

    private static NaviqoreProperties properties(Path tempDir,
                                                 GtfsRealtime.FeedHeader.Builder header) throws IOException {
        write(tempDir, GtfsRealtime.FeedMessage.newBuilder().setHeader(header));
        Path feed = tempDir.resolve("feed.pb");
        NaviqoreProperties properties = new NaviqoreProperties();
        properties.getGtfs()
                .getStaticFeed()
                .setUri(GtfsScheduleDataset.SAMPLE_FEED_1.getZip(tempDir).getAbsolutePath());
        properties.getGtfs().getRealtime().setUri(feed.toString());
        return properties;
    }

    private static PublicTransitSpringService service(Path tempDir,
                                                      GtfsRealtime.FeedHeader.Builder header) throws IOException {
        NaviqoreProperties properties = properties(tempDir, header);
        return new PublicTransitSpringService(new ServiceConfigParser(properties), properties);
    }

    /**
     * Creates the service with a static feed read by a repository wrapping that of the properties.
     */
    private static PublicTransitSpringService service(Path tempDir, GtfsRealtime.FeedHeader.Builder header,
                                                      UnaryOperator<TimetableRepository> wrap) throws IOException {
        NaviqoreProperties properties = properties(tempDir, header);
        ServiceConfig parsed = new ServiceConfigParser(properties).getServiceConfig();
        ServiceConfig config = ServiceConfig.builder()
                .timetableRepository(wrap.apply(parsed.getTimetableRepository()))
                .realtimeRepository(parsed.getRealtimeRepository())
                .build();
        ServiceConfigParser parser = new ServiceConfigParser(properties) {
            @Override
            public ServiceConfig getServiceConfig() {
                return config;
            }
        };
        return new PublicTransitSpringService(parser, properties);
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

    /**
     * The service is built anew at an update of the static feed, which keeps the realtime update of the newest feed
     * read, here a cancellation, while the feed is older or cannot be read, until a newer feed replaces it.
     */
    @Test
    void updateOfTheStaticFeed_keepsTheRealtimeUpdateOfTheNewestFeed(@TempDir Path tempDir) throws Exception {
        GtfsRealtime.FeedEntity cancellation = GtfsRealtime.FeedEntity.newBuilder()
                .setId("1")
                .setTripUpdate(GtfsRealtime.TripUpdate.newBuilder()
                        .setTrip(GtfsRealtime.TripDescriptor.newBuilder()
                                .setTripId("AB1")
                                .setStartDate("20070605")
                                .setScheduleRelationship(GtfsRealtime.TripDescriptor.ScheduleRelationship.CANCELED)))
                .build();
        PublicTransitSpringService service = service(tempDir,
                header().setTimestamp(CREATED_AT.minusSeconds(60).getEpochSecond()));
        write(tempDir, GtfsRealtime.FeedMessage.newBuilder()
                .setHeader(header().setTimestamp(CREATED_AT.getEpochSecond()))
                .addEntity(cancellation));
        service.updateRealtimeTask();
        assertEquals(Optional.of(CREATED_AT), service.getRealtimeUpdatedAt());
        assertTrue(service.getTripById("AB1", DAY).isCanceled());

        write(tempDir, GtfsRealtime.FeedMessage.newBuilder()
                .setHeader(header().setTimestamp(CREATED_AT.minusSeconds(30).getEpochSecond())));
        service.updateStaticScheduleTask();
        assertEquals(Optional.of(CREATED_AT), service.getRealtimeUpdatedAt());
        assertTrue(service.getTripById("AB1", DAY).isCanceled());

        write(tempDir, GtfsRealtime.FeedMessage.newBuilder().setHeader(header()));
        service.updateStaticScheduleTask();
        assertEquals(Optional.of(CREATED_AT), service.getRealtimeUpdatedAt());
        assertTrue(service.getTripById("AB1", DAY).isCanceled());

        write(tempDir, GtfsRealtime.FeedMessage.newBuilder()
                .setHeader(header().setTimestamp(CREATED_AT.plusSeconds(30).getEpochSecond())));
        service.updateStaticScheduleTask();
        assertEquals(Optional.of(CREATED_AT.plusSeconds(30)), service.getRealtimeUpdatedAt());
        assertFalse(service.getTripById("AB1", DAY).isCanceled());
    }

    /**
     * A realtime update goes on while an update of the static feed reads the feed, which here waits until the realtime
     * update is done.
     */
    @Test
    void realtimeUpdate_goesOnWhileTheStaticFeedIsRead(@TempDir Path tempDir) throws Exception {
        AtomicBoolean hold = new AtomicBoolean();
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        PublicTransitSpringService service = service(tempDir,
                header().setTimestamp(CREATED_AT.minusSeconds(60).getEpochSecond()), repository -> () -> {
                    if (hold.get()) {
                        reading.countDown();
                        release.await();
                    }
                    return repository.get();
                });
        Instant loadedAt = service.getScheduleLoadedAt().orElseThrow();

        hold.set(true);
        Thread staticUpdate = Thread.ofPlatform().start(service::updateStaticScheduleTask);
        try {
            assertTrue(reading.await(10, TimeUnit.SECONDS));
            write(tempDir, GtfsRealtime.FeedMessage.newBuilder()
                    .setHeader(header().setTimestamp(CREATED_AT.getEpochSecond())));
            assertTimeoutPreemptively(Duration.ofSeconds(10), service::updateRealtimeTask);
            assertEquals(Optional.of(CREATED_AT), service.getRealtimeUpdatedAt());
        } finally {
            release.countDown();
            staticUpdate.join();
        }

        assertTrue(service.getScheduleLoadedAt().orElseThrow().isAfter(loadedAt));
        assertEquals(Optional.of(CREATED_AT), service.getRealtimeUpdatedAt());
    }
}
