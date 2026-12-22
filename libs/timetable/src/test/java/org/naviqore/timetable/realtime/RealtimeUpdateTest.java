package org.naviqore.timetable.realtime;

import org.junit.jupiter.api.Test;
import org.naviqore.timetable.type.ServiceDayTime;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Month;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A realtime update holds at most one update of a trip on a service day, and an update keeps the times of its trip in
 * order.
 */
class RealtimeUpdateTest {

    private static final LocalDate DAY = LocalDate.of(2026, Month.DECEMBER, 14);

    private static StopTimeUpdate at(int arrival, int departure) {
        return new StopTimeUpdate(new ServiceDayTime(arrival), new ServiceDayTime(departure), false);
    }

    @Test
    void stopTimeUpdate_arrivingAfterItDeparts_isRefused() {
        assertThatThrownBy(() -> at(600, 540)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tripUpdate_leavingAStopAfterItArrivesAtTheNext_isRefused() {
        List<StopTimeUpdate> stopTimeUpdates = List.of(at(0, 660), at(600, 600));

        assertThatThrownBy(() -> new TripUpdate("trip", DAY, false, stopTimeUpdates)).isInstanceOf(
                IllegalArgumentException.class);
    }

    @Test
    void tripUpdate_hasStopTimeUpdatesIfAndOnlyIfItRuns() {
        List<StopTimeUpdate> stopTimeUpdates = List.of(at(0, 0));

        assertThat(TripUpdate.canceled("trip", DAY).stopTimeUpdates()).isEmpty();
        assertThatThrownBy(() -> new TripUpdate("trip", DAY, true, stopTimeUpdates)).isInstanceOf(
                IllegalArgumentException.class);
        assertThatThrownBy(() -> new TripUpdate("trip", DAY, false, List.of())).isInstanceOf(
                IllegalArgumentException.class);
    }

    @Test
    void realtimeUpdate_findsTheUpdateOfATripOnItsServiceDay() {
        TripUpdate update = new TripUpdate("trip", DAY, false, List.of(at(0, 0), at(600, 600)));
        RealtimeUpdate realtimeUpdate = new RealtimeUpdate(Instant.EPOCH, List.of(update));

        assertThat(realtimeUpdate.getTripUpdate("trip", DAY)).contains(update);
        assertThat(realtimeUpdate.getTripUpdate("trip", DAY.plusDays(1))).isEmpty();
        assertThat(realtimeUpdate.getTripUpdate("other", DAY)).isEmpty();
    }

    @Test
    void realtimeUpdate_withTwoUpdatesOfATripOnAServiceDay_isRefused() {
        List<TripUpdate> updates = List.of(TripUpdate.canceled("trip", DAY), TripUpdate.canceled("trip", DAY));

        assertThatThrownBy(() -> new RealtimeUpdate(Instant.EPOCH, updates)).isInstanceOf(
                IllegalArgumentException.class);
    }
}
