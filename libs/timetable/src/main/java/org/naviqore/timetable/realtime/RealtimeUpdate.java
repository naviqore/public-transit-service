package org.naviqore.timetable.realtime;

import lombok.Getter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The realtime update of a timetable: the trips that run otherwise than scheduled on a service day, as a realtime feed
 * reported them at an instant. The trips it does not name run as scheduled. An update replaces the one before: it holds
 * the whole realtime state, not the changes since.
 */
public final class RealtimeUpdate {

    /**
     * When the feed reported the update.
     */
    @Getter
    private final Instant timestamp;

    private final Map<TripOnServiceDay, TripUpdate> tripUpdates;

    /**
     * @param timestamp   when the feed reported the update.
     * @param tripUpdates the updates of the trips, at most one for a trip on a service day.
     */
    public RealtimeUpdate(Instant timestamp, Collection<TripUpdate> tripUpdates) {
        this.timestamp = timestamp;
        Map<TripOnServiceDay, TripUpdate> updates = HashMap.newHashMap(tripUpdates.size());
        for (TripUpdate tripUpdate : tripUpdates) {
            TripOnServiceDay key = new TripOnServiceDay(tripUpdate.tripId(), tripUpdate.serviceDay());
            if (updates.put(key, tripUpdate) != null) {
                throw new IllegalArgumentException(
                        "Trip " + key.tripId() + " is updated twice on " + key.serviceDay() + ".");
            }
        }
        this.tripUpdates = Map.copyOf(updates);
    }

    /**
     * Retrieves the updates of all trips.
     *
     * @return the updates, in no particular order
     */
    public Collection<TripUpdate> getTripUpdates() {
        return tripUpdates.values();
    }

    /**
     * Retrieves the update of a trip on a service day.
     *
     * @param tripId     the trip
     * @param serviceDay the service day
     * @return the update, which may expect the trip as scheduled, or empty if there is none of the trip that day
     */
    public Optional<TripUpdate> getTripUpdate(String tripId, LocalDate serviceDay) {
        return Optional.ofNullable(tripUpdates.get(new TripOnServiceDay(tripId, serviceDay)));
    }

    private record TripOnServiceDay(String tripId, LocalDate serviceDay) {
    }

}
