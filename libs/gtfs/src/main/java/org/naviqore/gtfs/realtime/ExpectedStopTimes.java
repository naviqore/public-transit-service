package org.naviqore.gtfs.realtime;

import com.google.transit.realtime.GtfsRealtime;
import org.jspecify.annotations.Nullable;
import org.naviqore.timetable.model.Stop;
import org.naviqore.timetable.model.StopTime;
import org.naviqore.timetable.model.Trip;
import org.naviqore.timetable.realtime.StopTimeUpdate;
import org.naviqore.timetable.type.ServiceDayTime;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The times a trip is expected at its stops on a service day, by the stop time updates of a GTFS Realtime trip update.
 * <p>
 * An update names its stop by the stop id, at the stop time of the trip that calls there next after the stop of the
 * update before, or at another stop of the same station if the trip changes its platform; the stop sequence of an
 * update is not read, as the timetable does not keep it, so an update without a stop id, or of a stop the trip does not
 * call at after the one before, is left out and counted.
 * <p>
 * The delay of an update, given or the difference between the time of an event and its scheduled time, is propagated to
 * the stops after it up to the next update: through a skipped stop, but not past an update without data, from which on
 * the stops are expected as scheduled. A delay of the trip itself applies to the stops before the first update. The
 * times then may run backward, where a later update expects a smaller delay than the one propagated to the stops before
 * it, or where an early stop is the first one updated: the times of the stops without an update of their own are then
 * moved earlier, as far as needed to keep the times of the trip in order, as a trip cannot leave a stop after it
 * arrives at the next. If the updates themselves run backward, the later times are moved later, and the trip counts as
 * clamped.
 */
final class ExpectedStopTimes {

    private final List<? extends StopTime> stopTimes;
    private final Map<String, ? extends Stop> stops;
    private final long startOfServiceDay;

    private final long[] arrivals;
    private final long[] departures;
    private final boolean[] skipped;
    // whether the times of a stop are given by an update, else propagated or scheduled
    private final boolean[] updated;
    private int unmatched;
    private boolean clamped;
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
        this.updated = new boolean[size];
    }

    private static String getStationId(Stop stop) {
        return stop.getParent().<Stop>map(parent -> parent).orElse(stop).getId();
    }

    /**
     * Applies the updates of a trip update. It changes nothing if neither the trip update nor any of its stop time
     * updates gives a time or skips a stop, and it cannot be applied if a time is before the start of the service day.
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

        clamp();
        return toStopTimeUpdates();
    }

    /**
     * Gets the number of stop time updates left out, as none of the stops after the one before is theirs.
     */
    int getUnmatched() {
        return unmatched;
    }

    /**
     * Checks whether the updates ran backward, so that later times were moved later.
     */
    boolean isClamped() {
        return clamped;
    }

    /**
     * Checks whether the updates cannot be applied, as a time is before the start of the service day.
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
            int index = stopTimeUpdate.hasStopId() ? find(stopTimeUpdate.getStopId(), position) : -1;
            if (index < 0) {
                unmatched++;
                continue;
            }
            updates[index] = stopTimeUpdate;
            position = index + 1;
        }
        return updates;
    }

    // the first stop time from the position on at the stop, else at another stop of its station, or -1
    private int find(String stopId, int position) {
        for (int i = position; i < stopTimes.size(); i++) {
            if (stopTimes.get(i).stop().getId().equals(stopId)) {
                return i;
            }
        }

        Stop stop = stops.get(stopId);
        if (stop == null) {
            return -1;
        }
        String stationId = getStationId(stop);
        for (int i = position; i < stopTimes.size(); i++) {
            if (getStationId(stopTimes.get(i).stop()).equals(stationId)) {
                return i;
            }
        }

        return -1;
    }

    private void propagate(int i, @Nullable Long delay) {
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
        updated[i] = true;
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

    private void clamp() {
        // move the times without an update of their own earlier, where a later time is earlier
        for (int i = stopTimes.size() - 1; i >= 0; i--) {
            if (updated[i]) {
                continue;
            }
            if (i + 1 < stopTimes.size()) {
                departures[i] = Math.min(departures[i], arrivals[i + 1]);
            }
            arrivals[i] = Math.min(arrivals[i], departures[i]);
        }

        // move the times of updates that run backward later
        for (int i = 0; i < stopTimes.size(); i++) {
            if (i > 0 && arrivals[i] < departures[i - 1]) {
                arrivals[i] = departures[i - 1];
                clamped = true;
            }
            if (departures[i] < arrivals[i]) {
                departures[i] = arrivals[i];
                clamped = true;
            }
        }
    }

    private @Nullable List<StopTimeUpdate> toStopTimeUpdates() {
        List<StopTimeUpdate> stopTimeUpdates = new ArrayList<>(stopTimes.size());
        for (int i = 0; i < stopTimes.size(); i++) {
            boolean beforeServiceDay = arrivals[i] < 0;
            boolean outOfRange = departures[i] > Integer.MAX_VALUE;
            if (beforeServiceDay || outOfRange) {
                invalid = true;
                return null;
            }
            stopTimeUpdates.add(
                    new StopTimeUpdate(new ServiceDayTime((int) arrivals[i]), new ServiceDayTime((int) departures[i]),
                            skipped[i]));
        }
        return stopTimeUpdates;
    }

}
