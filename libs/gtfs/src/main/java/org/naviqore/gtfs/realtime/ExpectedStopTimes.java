package org.naviqore.gtfs.realtime;

import com.google.transit.realtime.GtfsRealtime;
import org.jspecify.annotations.Nullable;
import org.naviqore.timetable.model.Stop;
import org.naviqore.timetable.model.StopTime;
import org.naviqore.timetable.model.Trip;
import org.naviqore.timetable.realtime.StopTimeUpdate;
import org.naviqore.timetable.type.ServiceDayTime;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/**
 * The times a trip is expected at its stops on a service day, by the stop time updates of a GTFS Realtime trip update.
 * <p>
 * An update names its stop time by the stop sequence, which tells the visits of a trip to the same stop apart, or else
 * by the stop id, at the stop time of the trip that calls there next after the stop of the update before, or at another
 * stop of the same station if the trip changes its platform. The stop id is used as well where the timetable does not
 * know the stop sequences of the trip, though not to find a stop time whose stop sequence it knows to be another. An
 * update of a stop time the trip does not have after the one of the update before is left out and counted.
 * <p>
 * The delay of an update, given or the difference between the time of an event and its scheduled time, is propagated to
 * the stops after it up to the next update: through a skipped stop, but not past an update without data, from which on
 * the stops are expected as scheduled and have no data. An event an update does not give, the arrival or the departure
 * of a stop it gives the other of, takes the delay of the other. A delay of the trip itself applies to the stops before
 * the first update, which otherwise have no data either. The times then may run backward, where a later update expects
 * a smaller delay than the one taken or propagated before it, or where an early stop is the first one updated: the
 * times no update gives are then moved earlier, as far as needed to keep the times of the trip in order, as a trip
 * cannot leave a stop after it arrives at the next; a departure to its scheduled time if the trip arrives before it, as
 * the trip may make up its delay during its stop. A time an update gives is not moved by one taken or propagated, as
 * the feed knows better. A stop without data moves no time before it, as its times are scheduled, not expected, so that
 * a delay of the trip before it is kept. If the times the updates give run backward, the later times are moved later,
 * and the trip counts as moved later; so are the times of a stop without data that the trip is expected to leave the
 * stop before after, and those taken or propagated earlier than a time before, though the trip does not count as moved
 * later for them. A time shortly before the start of the service day, where a trip leaving just after it is expected
 * early, is moved to the start, from which the times of the service day count. A stop without data whose times are
 * moved has them as its expected times, as the trip is routed at them, so that no answer gives it at its scheduled
 * times.
 * <p>
 * The updates cannot be applied if a time, as given or propagated before any is moved, is of another day: more than
 * {@link #MAXIMUM_BEFORE_START} before its start, more than {@link #MAXIMUM_EARLINESS} before its scheduled time or
 * more than {@link #MAXIMUM_DELAY} after it, as when the start date of the update is a day late or early and its times
 * are those of the trip of the day before or after.
 */
final class ExpectedStopTimes {

    // how far before the start of the service day a time is moved to it, as a trip is expected at most this early
    private static final long MAXIMUM_BEFORE_START = Duration.ofMinutes(15).toSeconds();
    // how far before its scheduled time a time may be; a time half a day earlier is closer to that of the day before
    private static final long MAXIMUM_EARLINESS = Duration.ofHours(12).toSeconds();
    // how far after its scheduled time a time may be; a time half a day later is closer to that of the day after
    private static final long MAXIMUM_DELAY = Duration.ofHours(12).toSeconds();
    // no stop time has the stop sequence, but the timetable does not know that of one, which then is found by its stop
    private static final int FIND_BY_STOP = -2;

    private final List<? extends StopTime> stopTimes;
    private final Map<String, ? extends Stop> stops;
    private final long startOfServiceDay;

    private final long[] arrivals;
    private final long[] departures;
    private final boolean[] skipped;
    private final boolean[] noData;
    // whether the arrival and the departure of a stop are given by an update, else taken from the other event of the
    // stop, propagated or scheduled
    private final boolean[] arrivalGiven;
    private final boolean[] departureGiven;
    private int unmatched;
    private boolean movedLater;
    private boolean movedToStart;
    private boolean invalid;

    /**
     * @param trip       the trip.
     * @param serviceDay the service day the trip is updated on.
     * @param stops      the stops of the timetable, by their id.
     */
    ExpectedStopTimes(Trip trip, LocalDate serviceDay, Map<String, ? extends Stop> stops) {
        this.stopTimes = trip.getStopTimes();
        this.stops = stops;
        this.startOfServiceDay = new ServiceDayTime(0).toZonedDateTime(serviceDay,
                trip.getRoute().getAgency().timezone()).toEpochSecond();
        int size = stopTimes.size();
        this.arrivals = new long[size];
        this.departures = new long[size];
        this.skipped = new boolean[size];
        this.noData = new boolean[size];
        this.arrivalGiven = new boolean[size];
        this.departureGiven = new boolean[size];
    }

    private static String getStationId(Stop stop) {
        return stop.getParent().<Stop>map(parent -> parent).orElse(stop).getId();
    }

    private static boolean isOfAnotherDay(long time, ServiceDayTime scheduled) {
        long earliest = Math.max(-MAXIMUM_BEFORE_START, scheduled.getTotalSeconds() - MAXIMUM_EARLINESS);
        long latest = Math.min(Integer.MAX_VALUE, scheduled.getTotalSeconds() + MAXIMUM_DELAY);
        return time < earliest || time > latest;
    }

    /**
     * Applies the updates of a trip update. It changes nothing if neither the trip update nor any of its stop time
     * updates gives a time or skips a stop, and it cannot be applied if a time is of another day.
     *
     * @param tripDelay       the delay of the trip, or null if the trip update has none.
     * @param stopTimeUpdates the stop time updates, in the order of the stops of the trip.
     * @return the expected times of the stops of the trip, or null if the updates change nothing or cannot be applied.
     */
    @Nullable List<StopTimeUpdate> apply(@Nullable Integer tripDelay,
                                         List<GtfsRealtime.TripUpdate.StopTimeUpdate> stopTimeUpdates) {
        GtfsRealtime.TripUpdate.@Nullable StopTimeUpdate[] updates = match(stopTimeUpdates);

        // propagate the delays forward; none means the stops are expected as scheduled
        Long delay = tripDelay == null ? null : tripDelay.longValue();
        boolean changes = delay != null;
        for (int i = 0; i < stopTimes.size(); i++) {
            GtfsRealtime.TripUpdate.StopTimeUpdate update = updates[i];
            if (update == null) {
                propagate(i, delay);
                continue;
            }

            switch (update.getScheduleRelationship()) {
                case SKIPPED -> {
                    skipped[i] = true;
                    changes = true;
                    propagate(i, delay);
                }
                // an unscheduled stop is one of a trip run by frequency, whose times are not read
                case NO_DATA, UNSCHEDULED -> {
                    delay = null;
                    propagate(i, null);
                }
                case SCHEDULED -> {
                    Long updatedDelay = setTimes(i, update);
                    if (updatedDelay == null) {
                        propagate(i, delay);
                    } else {
                        delay = updatedDelay;
                        changes = true;
                    }
                }
            }
        }

        if (!changes) {
            return null;
        }

        if (isOfAnotherDay()) {
            invalid = true;
            return null;
        }
        moveEarlier();
        moveLater();
        return toStopTimeUpdates();
    }

    /**
     * Gets the number of stop time updates left out, as none of the stops after the one before is theirs.
     */
    int getUnmatched() {
        return unmatched;
    }

    /**
     * Checks whether times of updates that ran backward were moved later.
     */
    boolean isMovedLater() {
        return movedLater;
    }

    /**
     * Checks whether times shortly before the start of the service day were moved to it.
     */
    boolean isMovedToStart() {
        return movedToStart;
    }

    /**
     * Checks whether the updates cannot be applied, as a time is of another day.
     */
    boolean isInvalid() {
        return invalid;
    }

    // the update of each stop time, or null
    private GtfsRealtime.TripUpdate.@Nullable StopTimeUpdate[] match(
            List<GtfsRealtime.TripUpdate.StopTimeUpdate> stopTimeUpdates) {
        GtfsRealtime.TripUpdate.@Nullable StopTimeUpdate[] updates = new GtfsRealtime.TripUpdate.StopTimeUpdate[stopTimes.size()];
        int position = 0;
        for (GtfsRealtime.TripUpdate.StopTimeUpdate stopTimeUpdate : stopTimeUpdates) {
            int index = find(stopTimeUpdate, position);
            if (index < 0) {
                unmatched++;
                continue;
            }
            updates[index] = stopTimeUpdate;
            position = index + 1;
        }
        return updates;
    }

    // the stop time of an update from the position on, or -1
    private int find(GtfsRealtime.TripUpdate.StopTimeUpdate stopTimeUpdate, int position) {
        OptionalInt stopSequence = OptionalInt.empty();
        if (stopTimeUpdate.hasStopSequence()) {
            stopSequence = OptionalInt.of(stopTimeUpdate.getStopSequence());
            int index = findStopSequence(stopSequence.getAsInt(), position);
            if (index != FIND_BY_STOP) {
                return index;
            }
        }
        return stopTimeUpdate.hasStopId() ? findStop(stopTimeUpdate.getStopId(), stopSequence, position) : -1;
    }

    // the stop time from the position on with the stop sequence, else FIND_BY_STOP if the stop sequence of one is
    // unknown, or -1
    private int findStopSequence(int stopSequence, int position) {
        boolean unknown = false;
        for (int i = position; i < stopTimes.size(); i++) {
            OptionalInt sequence = stopTimes.get(i).stopSequence();
            if (sequence.isEmpty()) {
                unknown = true;
            } else if (sequence.getAsInt() == stopSequence) {
                return i;
            }
        }
        return unknown ? FIND_BY_STOP : -1;
    }

    // the first stop time from the position on at the stop, else at another stop of its station, or -1; not one whose
    // stop sequence is known to be another than that of the update, if it has one
    private int findStop(String stopId, OptionalInt stopSequence, int position) {
        for (int i = position; i < stopTimes.size(); i++) {
            if (stopTimes.get(i).stop().getId().equals(stopId) && mayHave(i, stopSequence)) {
                return i;
            }
        }

        Stop stop = stops.get(stopId);
        if (stop == null) {
            return -1;
        }
        String stationId = getStationId(stop);
        for (int i = position; i < stopTimes.size(); i++) {
            if (getStationId(stopTimes.get(i).stop()).equals(stationId) && mayHave(i, stopSequence)) {
                return i;
            }
        }

        return -1;
    }

    // whether a stop time may have the stop sequence of an update: the update has none, or the timetable does not know
    // that of the stop time, as no stop time it knows that of has the one of the update, see findStopSequence
    private boolean mayHave(int i, OptionalInt stopSequence) {
        return stopSequence.isEmpty() || stopTimes.get(i).stopSequence().isEmpty();
    }

    private void propagate(int i, @Nullable Long delay) {
        noData[i] = delay == null;
        long shift = delay == null ? 0 : delay;
        arrivals[i] = stopTimes.get(i).arrival().getTotalSeconds() + shift;
        departures[i] = stopTimes.get(i).departure().getTotalSeconds() + shift;
    }

    /**
     * Sets the times of a stop by its update. An event without a time takes the delay of the other event of the stop.
     *
     * @return the delay of the departure, which is propagated, or null if the update gives no time.
     */
    private @Nullable Long setTimes(int i, GtfsRealtime.TripUpdate.StopTimeUpdate update) {
        StopTime stopTime = stopTimes.get(i);
        Long arrivalDelay = update.hasArrival() ? getDelay(update.getArrival(), stopTime.arrival()) : null;
        Long departureDelay = update.hasDeparture() ? getDelay(update.getDeparture(), stopTime.departure()) : null;
        arrivalGiven[i] = arrivalDelay != null;
        departureGiven[i] = departureDelay != null;
        if (arrivalDelay == null) {
            if (departureDelay == null) {
                return null;
            }
            arrivalDelay = departureDelay;
        } else if (departureDelay == null) {
            departureDelay = arrivalDelay;
        }

        arrivals[i] = stopTime.arrival().getTotalSeconds() + arrivalDelay;
        departures[i] = stopTime.departure().getTotalSeconds() + departureDelay;
        return departureDelay;
    }

    // the delay of an event, given or of its time, or null if it gives neither
    private @Nullable Long getDelay(GtfsRealtime.TripUpdate.StopTimeEvent event, ServiceDayTime scheduled) {
        if (event.hasTime()) {
            return event.getTime() - startOfServiceDay - scheduled.getTotalSeconds();
        }
        if (event.hasDelay()) {
            return (long) event.getDelay();
        }
        return null;
    }

    // moves the times no update gives earlier, where a later time is earlier: a departure to its scheduled time, as far
    // as the trip arrives before it, as it may make up a delay during its stop, but not after the arrival at the next
    // stop; a stop without data moves none before it, as its times are the scheduled ones, not expected, but the times
    // after it move it
    private void moveEarlier() {
        long latest = Long.MAX_VALUE;
        for (int i = stopTimes.size() - 1; i >= 0; i--) {
            if (!departureGiven[i] && departures[i] > latest) {
                long scheduled = stopTimes.get(i).departure().getTotalSeconds();
                departures[i] = Math.min(Math.max(arrivals[i], scheduled), latest);
            }
            if (!arrivalGiven[i]) {
                arrivals[i] = Math.min(arrivals[i], departures[i]);
            }
            if (!noData[i]) {
                latest = arrivals[i];
            }
        }
    }

    // whether a time is of another day, as given or propagated, before the times are moved, so that a time of another
    // day cannot be moved into the day; moving them earlier moves them only up to times after, and later up to times
    // before, which are of the day
    private boolean isOfAnotherDay() {
        for (int i = 0; i < stopTimes.size(); i++) {
            StopTime stopTime = stopTimes.get(i);
            boolean arrivalOfAnotherDay = isOfAnotherDay(arrivals[i], stopTime.arrival());
            if (arrivalOfAnotherDay || isOfAnotherDay(departures[i], stopTime.departure())) {
                return true;
            }
        }
        return false;
    }

    // moves the times before the start of the service day to it, and the times of updates that run backward later
    private void moveLater() {
        long earliest = 0;
        for (int i = 0; i < stopTimes.size(); i++) {
            if (arrivals[i] < earliest) {
                countMoved(arrivals[i], arrivalGiven[i]);
                arrivals[i] = earliest;
            }
            if (departures[i] < arrivals[i]) {
                countMoved(departures[i], departureGiven[i]);
                departures[i] = arrivals[i];
            }
            earliest = departures[i];
        }
    }

    // counts a time moved later: one before the start of the service day, else one an update gives, as the updates run
    // backward; not one taken from the other event of its stop or propagated, nor one of a stop without data, which
    // follows the stop before as the trip is expected there later than scheduled
    private void countMoved(long time, boolean given) {
        if (time < 0) {
            movedToStart = true;
        } else if (given) {
            movedLater = true;
        }
    }

    private List<StopTimeUpdate> toStopTimeUpdates() {
        List<StopTimeUpdate> stopTimeUpdates = new ArrayList<>(stopTimes.size());
        for (int i = 0; i < stopTimes.size(); i++) {
            StopTime stopTime = stopTimes.get(i);
            boolean arrivalMoved = arrivals[i] != stopTime.arrival().getTotalSeconds();
            boolean departureMoved = departures[i] != stopTime.departure().getTotalSeconds();
            stopTimeUpdates.add(
                    new StopTimeUpdate(new ServiceDayTime((int) arrivals[i]), new ServiceDayTime((int) departures[i]),
                            skipped[i], noData[i] && !arrivalMoved && !departureMoved));
        }
        return stopTimeUpdates;
    }

}
