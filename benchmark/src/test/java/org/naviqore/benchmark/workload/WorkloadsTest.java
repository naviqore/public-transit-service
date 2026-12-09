package org.naviqore.benchmark.workload;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.naviqore.benchmark.subject.ServiceSubject;
import org.naviqore.gtfs.schedule.GtfsScheduleDataset;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkloadsTest {

    private static ServiceSubject subject;

    @BeforeAll
    static void setUp(@TempDir Path directory) throws IOException {
        subject = new ServiceSubject();
        subject.read(GtfsScheduleDataset.SAMPLE_FEED_1.getZip(directory).getPath());
        subject.build();
    }

    @Test
    void drawsTheSameQueriesEveryTime() {
        for (String name : new String[]{Workloads.ANSWERS, Workloads.CONNECTIONS, Workloads.ISOLINES,
                Workloads.WINDOW_ISOLINES, Workloads.WINDOW_CONNECTIONS}) {
            assertEquals(Workloads.of(name, subject, null), Workloads.of(name, subject, null), name);
        }
    }

    @Test
    void answersCoverTheDaysOfTheTimetable() {
        // 24 pairs of stops; the sample feed has 8 changes of daylight saving time in its four years: 15 days with 3
        // connections each and 2 more at night on the 8 days of a change, 8 configurations on 9 days, 3 from and to
        // coordinates, and 112 isolines
        assertEquals(15 * 24 * 3 + 8 * 24 * 2 + 8 * 9 * 24 + 24 * 3 + 112,
                Workloads.of(Workloads.ANSWERS, subject, null).queries().size());
    }

    @Test
    void timingWorkloadsHaveTheirSizes() {
        assertEquals(450, Workloads.of(Workloads.CONNECTIONS, subject, null).queries().size());
        assertEquals(20, Workloads.of(Workloads.ISOLINES, subject, null).queries().size());
        assertEquals(5, Workloads.of(Workloads.WINDOW_ISOLINES, subject, null).queries().size());
        // 4 pairs of hubs and 20 of random stops, departing and arriving
        assertEquals(48, Workloads.of(Workloads.WINDOW_CONNECTIONS, subject, null).queries().size());
    }

    @Test
    void withARealtimeUpdate_queriesTheHoursAfterIt() {
        ZoneId zone = ZoneId.of(subject.zone());
        LocalDate day = LocalDate.parse(subject.validity().getFirst()).plusDays(3);
        Instant timestamp = day.atTime(17, 34).atZone(zone).toInstant();
        OffsetDateTime halfHour = day.atTime(17, 30).atZone(zone).toOffsetDateTime();

        List<OffsetDateTime> times = Workloads.of(Workloads.CONNECTIONS, subject, timestamp)
                .queries()
                .stream()
                .map(Query::time)
                .distinct()
                .toList();

        assertEquals(List.of(halfHour.plusMinutes(15), halfHour.plusMinutes(60), halfHour.plusMinutes(105)), times);
        // the day of the update alone: 24 pairs of stops with 3 connections each, 8 configurations, 3 from and to
        // coordinates, and 76 isolines
        List<Query> answers = Workloads.of(Workloads.ANSWERS, subject, timestamp).queries();
        assertEquals(24 * 3 + 8 * 24 + 24 * 3 + 76, answers.size());
        assertEquals(List.of(day), answers.stream().map(query -> query.time().toLocalDate()).distinct().toList());
    }

    @Test
    void realtimeWorkload_needsARealtimeUpdate() {
        assertThrows(IllegalArgumentException.class, () -> Workloads.of(Workloads.REALTIME, subject, null));
    }

    @Test
    void realtimeWorkload_withoutChangedTrips_connectsRandomStopsInTheHoursAfterTheUpdate() {
        ZoneId zone = ZoneId.of(subject.zone());
        LocalDate day = LocalDate.parse(subject.validity().getFirst()).plusDays(3);
        Instant timestamp = day.atTime(17, 34).atZone(zone).toInstant();
        OffsetDateTime halfHour = day.atTime(17, 30).atZone(zone).toOffsetDateTime();

        List<Query> queries = Workloads.of(Workloads.REALTIME, subject, timestamp).queries();

        // the subject applied no update, so there are no calls of changed trips: 200 pairs of random stops
        assertEquals(200, queries.size());
        assertEquals(queries, Workloads.of(Workloads.REALTIME, subject, timestamp).queries());
        assertTrue(queries.stream()
                .map(Query::time)
                .allMatch(time -> !time.isBefore(halfHour) && time.isBefore(halfHour.plusHours(4))));
    }

    @Test
    void rejectsAnUnknownWorkload() {
        assertThrows(IllegalArgumentException.class, () -> Workloads.of("everything", subject, null));
    }

}
