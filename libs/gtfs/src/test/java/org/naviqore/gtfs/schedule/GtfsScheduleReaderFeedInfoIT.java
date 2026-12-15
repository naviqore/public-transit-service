package org.naviqore.gtfs.schedule;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.naviqore.gtfs.schedule.model.GtfsSchedule;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The version of a schedule, the feed_version of the only record of its feed_info.txt.
 */
class GtfsScheduleReaderFeedInfoIT {

    private static final GtfsScheduleDataset GTFS_SCHEDULE_DATASET = GtfsScheduleDataset.SAMPLE_FEED_1;
    private static final String HEADER = "feed_publisher_name,feed_publisher_url,feed_lang,feed_version\n";

    private static GtfsSchedule read(Path directory) throws IOException {
        return new GtfsScheduleReader().read(directory.toString());
    }

    @Test
    void versionOfTheFeedInfo_isTheVersionOfTheSchedule(@TempDir Path tempDir) throws IOException {
        Path directory = GTFS_SCHEDULE_DATASET.getUnzipped(tempDir).toPath();
        Files.writeString(directory.resolve("feed_info.txt"), HEADER + "Publisher,https://example.org,en,2026-12-14\n");

        assertThat(read(directory).getVersion()).contains("2026-12-14");
    }

    @Test
    void scheduleWithoutFeedInfo_hasNoVersion(@TempDir Path tempDir) throws IOException {
        Path directory = GTFS_SCHEDULE_DATASET.getUnzipped(tempDir).toPath();

        assertThat(read(directory).getVersion()).isEmpty();
    }

    @Test
    void feedInfoWithoutVersion_givesNoVersion(@TempDir Path tempDir) throws IOException {
        Path directory = GTFS_SCHEDULE_DATASET.getUnzipped(tempDir).toPath();
        Files.writeString(directory.resolve("feed_info.txt"), HEADER + "Publisher,https://example.org,en,\n");

        assertThat(read(directory).getVersion()).isEmpty();
    }

    @Test
    void recordsAfterTheFirst_areSkipped(@TempDir Path tempDir) throws IOException {
        Path directory = GTFS_SCHEDULE_DATASET.getUnzipped(tempDir).toPath();
        Files.writeString(directory.resolve("feed_info.txt"),
                HEADER + "Publisher,https://example.org,en,1\nPublisher,https://example.org,en,2\n");

        assertThat(read(directory).getVersion()).contains("1");
    }

}
