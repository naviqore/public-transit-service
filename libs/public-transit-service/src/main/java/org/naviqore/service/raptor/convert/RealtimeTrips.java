package org.naviqore.service.raptor.convert;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.naviqore.timetable.model.StopTime;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.model.Trip;
import org.naviqore.timetable.realtime.RealtimeUpdate;
import org.naviqore.timetable.realtime.StopTimeUpdate;
import org.naviqore.timetable.realtime.TripUpdate;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * The trips of a timetable that run otherwise than scheduled by a realtime update, as RAPTOR runs them. A trip whose
 * update changes it on a service day, at another time or skipping a stop, runs that day as a trip of its own, its
 * realtime trip, at the expected times, in the realtime layer over the router (see
 * {@link org.naviqore.raptor.router.RealtimeLayer}). Neither the trip itself nor a canceled one runs on the day it is
 * changed. An update that expects a trip as scheduled leaves it running as scheduled, but is kept as well, so that the
 * trip is known to be on time.
 * <p>
 * An update of a trip the timetable does not have, or with another number of stop times, is left out.
 */
@Slf4j
public final class RealtimeTrips {

    /**
     * No realtime update: all trips run as scheduled.
     */
    public static final RealtimeTrips NONE = new RealtimeTrips();

    private static final String REALTIME_SUFFIX = "@realtime";

    private final @Nullable Instant timestamp;
    private final Map<String, Map<LocalDate, TripUpdate>> tripUpdates;
    private final Map<String, Set<LocalDate>> changedServiceDays;
    private final Map<String, RealtimeTrip> realtimeTrips;

    /**
     * The most seconds a stop time is expected later than scheduled, or none.
     */
    @Getter
    private final int maximumDelay;

    /**
     * The most seconds a stop time is expected earlier than scheduled, or none.
     */
    @Getter
    private final int maximumEarliness;

    private RealtimeTrips() {
        this.timestamp = null;
        this.tripUpdates = Map.of();
        this.changedServiceDays = Map.of();
        this.realtimeTrips = Map.of();
        this.maximumDelay = 0;
        this.maximumEarliness = 0;
    }

    public RealtimeTrips(Timetable schedule, RealtimeUpdate update) {
        this.timestamp = update.getTimestamp();
        Map<String, Map<LocalDate, TripUpdate>> updates = new HashMap<>();
        Map<String, Set<LocalDate>> changedDays = new HashMap<>();
        Map<String, RealtimeTrip> trips = new HashMap<>();
        int delay = 0;
        int earliness = 0;
        int leftOut = 0;

        for (TripUpdate tripUpdate : update.getTripUpdates()) {
            Trip trip = schedule.getTrips().get(tripUpdate.tripId());
            if (trip == null || !isOf(tripUpdate, trip)) {
                leftOut++;
                continue;
            }

            updates.computeIfAbsent(trip.getId(), _ -> new HashMap<>()).put(tripUpdate.serviceDay(), tripUpdate);
            if (isAsScheduled(tripUpdate, trip)) {
                continue;
            }

            changedDays.computeIfAbsent(trip.getId(), _ -> new HashSet<>()).add(tripUpdate.serviceDay());
            if (tripUpdate.canceled()) {
                continue;
            }

            RealtimeTrip realtimeTrip = new RealtimeTrip(getTripId(schedule, tripUpdate), trip, tripUpdate);
            trips.put(realtimeTrip.id(), realtimeTrip);
            List<? extends StopTime> stopTimes = trip.getStopTimes();
            for (int i = 0; i < stopTimes.size(); i++) {
                StopTime stopTime = stopTimes.get(i);
                StopTimeUpdate stopTimeUpdate = tripUpdate.stopTimeUpdates().get(i);
                int arrivalShift = stopTimeUpdate.arrival().getTotalSeconds() - stopTime.arrival().getTotalSeconds();
                int departureShift = stopTimeUpdate.departure().getTotalSeconds() - stopTime.departure()
                        .getTotalSeconds();
                delay = Math.max(delay, Math.max(arrivalShift, departureShift));
                earliness = Math.max(earliness, -Math.min(arrivalShift, departureShift));
            }
        }

        if (leftOut > 0) {
            log.warn("Left out {} of {} trip updates, of trips the timetable does not have or with other stop times",
                    leftOut, update.getTripUpdates().size());
        }

        changedDays.replaceAll((_, days) -> Collections.unmodifiableSet(days));
        this.tripUpdates = updates;
        this.changedServiceDays = changedDays;
        this.realtimeTrips = trips;
        this.maximumDelay = delay;
        this.maximumEarliness = earliness;
    }

    // the id of the realtime trip of an update: the id of its trip and its service day, with primes added while a trip
    // of the timetable has it; its trip and service day can still be read from it, so no two updates share an id
    private static String getTripId(Timetable schedule, TripUpdate tripUpdate) {
        StringBuilder id = new StringBuilder(tripUpdate.tripId() + REALTIME_SUFFIX + ":" + tripUpdate.serviceDay());
        while (schedule.getTrips().containsKey(id.toString())) {
            id.append('\'');
        }
        return id.toString();
    }

    // an update that is not canceled has a stop time update for each stop time of the trip
    private static boolean isOf(TripUpdate tripUpdate, Trip trip) {
        return tripUpdate.canceled() || tripUpdate.stopTimeUpdates().size() == trip.getStopTimes().size();
    }

    private static boolean isAsScheduled(TripUpdate tripUpdate, Trip trip) {
        if (tripUpdate.canceled()) {
            return false;
        }
        List<? extends StopTime> stopTimes = trip.getStopTimes();
        for (int i = 0; i < stopTimes.size(); i++) {
            StopTimeUpdate stopTimeUpdate = tripUpdate.stopTimeUpdates().get(i);
            boolean sameArrival = stopTimeUpdate.arrival().equals(stopTimes.get(i).arrival());
            boolean sameDeparture = stopTimeUpdate.departure().equals(stopTimes.get(i).departure());
            if (stopTimeUpdate.skipped() || !sameArrival || !sameDeparture) {
                return false;
            }
        }
        return true;
    }

    /**
     * Retrieves when the feed reported the realtime update.
     *
     * @return the timestamp, or empty without an update
     */
    public Optional<Instant> getTimestamp() {
        return Optional.ofNullable(timestamp);
    }

    /**
     * Retrieves the update of a trip on a service day, which may expect it as scheduled.
     *
     * @return the update, or empty if the trip has none that day
     */
    public Optional<TripUpdate> getTripUpdate(String tripId, LocalDate serviceDay) {
        Map<LocalDate, TripUpdate> updates = tripUpdates.get(tripId);
        return updates == null ? Optional.empty() : Optional.ofNullable(updates.get(serviceDay));
    }

    /**
     * Checks whether the update of a trip deletes it on a service day: it does not run and is not shown.
     */
    public boolean isDeleted(String tripId, LocalDate serviceDay) {
        return getTripUpdate(tripId, serviceDay).map(TripUpdate::deleted).orElse(false);
    }

    /**
     * Retrieves the service days the update of a trip changes it on, canceled or not: it does not run as scheduled on
     * them.
     */
    public Set<LocalDate> getChangedServiceDays(String tripId) {
        return changedServiceDays.getOrDefault(tripId, Set.of());
    }

    /**
     * Retrieves the trips changed on a service day or more, canceled or not, see
     * {@link #getChangedServiceDays(String)}.
     */
    public Set<String> getChangedTripIds() {
        return Collections.unmodifiableSet(changedServiceDays.keySet());
    }

    /**
     * Retrieves a realtime trip by its id in RAPTOR.
     *
     * @return the realtime trip, or null if the id is the one of a trip of the timetable
     */
    public @Nullable RealtimeTrip getRealtimeTrip(String id) {
        return realtimeTrips.get(id);
    }

    /**
     * Retrieves all realtime trips, in no particular order.
     */
    public Collection<RealtimeTrip> getRealtimeTrips() {
        return Collections.unmodifiableCollection(realtimeTrips.values());
    }

    /**
     * Checks whether another realtime update of the same timetable changes the same trips on the same service days to
     * the same times, so that RAPTOR runs the trips alike by both: the updates expecting trips as scheduled may differ,
     * and so may whether a stop has data, which only the answers tell. The trips are compared by their ids, as those of
     * one timetable are; a trip of another timetable with the same id but other stop times does not run alike.
     */
    public boolean hasSameChanges(RealtimeTrips other) {
        boolean sameTrips = realtimeTrips.size() == other.realtimeTrips.size();
        if (!sameTrips || !changedServiceDays.equals(other.changedServiceDays)) {
            return false;
        }
        for (RealtimeTrip realtimeTrip : realtimeTrips.values()) {
            RealtimeTrip otherTrip = other.realtimeTrips.get(realtimeTrip.id());
            if (otherTrip == null || !realtimeTrip.runsAlike(otherTrip)) {
                return false;
            }
        }
        return true;
    }

    /**
     * A trip of the timetable on a service day it runs at the times of its update.
     *
     * @param id     the id of the realtime trip in RAPTOR.
     * @param trip   the trip of the timetable.
     * @param update the update of the trip, which is not canceled.
     */
    public record RealtimeTrip(String id, Trip trip, TripUpdate update) {

        public LocalDate serviceDay() {
            return update.serviceDay();
        }

        // whether RAPTOR runs another realtime trip alike: the same trip on the same service day, at the same times and
        // skipping the same stops
        private boolean runsAlike(RealtimeTrip other) {
            if (!trip.equals(other.trip) || !serviceDay().equals(other.serviceDay())) {
                return false;
            }
            List<StopTimeUpdate> stopTimeUpdates = update.stopTimeUpdates();
            List<StopTimeUpdate> otherStopTimeUpdates = other.update.stopTimeUpdates();
            if (stopTimeUpdates.size() != otherStopTimeUpdates.size()) {
                return false;
            }
            for (int i = 0; i < stopTimeUpdates.size(); i++) {
                StopTimeUpdate stopTimeUpdate = stopTimeUpdates.get(i);
                StopTimeUpdate otherStopTimeUpdate = otherStopTimeUpdates.get(i);
                boolean sameArrival = stopTimeUpdate.arrival().equals(otherStopTimeUpdate.arrival());
                boolean sameDeparture = stopTimeUpdate.departure().equals(otherStopTimeUpdate.departure());
                if (!sameArrival || !sameDeparture || stopTimeUpdate.skipped() != otherStopTimeUpdate.skipped()) {
                    return false;
                }
            }
            return true;
        }

    }

}
