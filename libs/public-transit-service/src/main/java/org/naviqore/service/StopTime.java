package org.naviqore.service;

import java.time.OffsetDateTime;

/**
 * The times a trip calls at a stop: as expected, by the realtime update of the trip if it has one, and as scheduled.
 */
public interface StopTime {

    Trip getTrip();

    Stop getStop();

    /**
     * Retrieves when the trip arrives at the stop: as expected by its realtime update, else as scheduled.
     */
    OffsetDateTime getArrivalTime();

    /**
     * Retrieves when the trip departs from the stop: as expected by its realtime update, else as scheduled.
     */
    OffsetDateTime getDepartureTime();

    OffsetDateTime getScheduledArrivalTime();

    OffsetDateTime getScheduledDepartureTime();

    /**
     * Checks if the trip skips the stop by its realtime update: passengers can neither board nor alight there.
     *
     * @return true if the trip skips the stop, false otherwise
     */
    boolean isSkipped();

}
