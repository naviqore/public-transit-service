package org.naviqore.timetable.realtime;

import java.time.LocalDate;
import java.util.List;

/**
 * The realtime state of a trip of the timetable on one of its service days: canceled, or expected at each of its stops,
 * see {@link StopTimeUpdate}.
 *
 * @param tripId          the trip.
 * @param serviceDay      the service day the trip runs otherwise than scheduled.
 * @param canceled        whether the trip does not run on the service day.
 * @param stopTimeUpdates the expected times at the stops of the trip, one for each of its stop times and in their
 *                        order; none if the trip is canceled.
 */
public record TripUpdate(String tripId, LocalDate serviceDay, boolean canceled, List<StopTimeUpdate> stopTimeUpdates) {

    public TripUpdate {
        String trip = "Trip " + tripId + " on " + serviceDay;
        if (canceled != stopTimeUpdates.isEmpty()) {
            throw new IllegalArgumentException(trip + " has stop time updates if and only if it runs.");
        }
        for (int i = 1; i < stopTimeUpdates.size(); i++) {
            if (stopTimeUpdates.get(i - 1).departure().compareTo(stopTimeUpdates.get(i).arrival()) > 0) {
                throw new IllegalArgumentException(trip + " leaves stop " + (i - 1) + " after it arrives at the next.");
            }
        }
        stopTimeUpdates = List.copyOf(stopTimeUpdates);
    }

    /**
     * Creates the update of a trip that does not run on a service day.
     */
    public static TripUpdate canceled(String tripId, LocalDate serviceDay) {
        return new TripUpdate(tripId, serviceDay, true, List.of());
    }

}
