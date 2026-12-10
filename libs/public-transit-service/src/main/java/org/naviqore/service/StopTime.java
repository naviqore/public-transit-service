package org.naviqore.service;

import java.time.OffsetDateTime;
import java.util.Optional;

/**
 * The times a trip calls at a stop: as scheduled, and as expected by the realtime update of the trip if it has one.
 */
public interface StopTime {

    Trip getTrip();

    Stop getStop();

    /**
     * Retrieves when the trip arrives at the stop as scheduled.
     */
    OffsetDateTime getArrivalTime();

    /**
     * Retrieves when the trip departs from the stop as scheduled.
     */
    OffsetDateTime getDepartureTime();

    /**
     * Retrieves when the trip arrives at the stop as expected by its realtime update.
     *
     * @return the expected arrival, or empty if the trip has no realtime update, is canceled or the update has no data
     * for the stop, see {@link Trip#isRealtime()}
     */
    default Optional<OffsetDateTime> getExpectedArrivalTime() {
        return Optional.empty();
    }

    /**
     * Retrieves when the trip departs from the stop as expected by its realtime update.
     *
     * @return the expected departure, or empty if the trip has no realtime update, is canceled or the update has no
     * data for the stop, see {@link Trip#isRealtime()}
     */
    default Optional<OffsetDateTime> getExpectedDepartureTime() {
        return Optional.empty();
    }

    /**
     * Checks if the trip skips the stop by its realtime update: passengers can neither board nor alight there.
     *
     * @return true if the trip skips the stop, false otherwise
     */
    default boolean isSkipped() {
        return false;
    }

}
