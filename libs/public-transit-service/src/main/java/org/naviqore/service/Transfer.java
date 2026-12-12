package org.naviqore.service;

import java.time.OffsetDateTime;
import java.util.Optional;

/**
 * A transfer is a walk between two stops.
 * <p>
 * Typically, a transfer occurs between two public transit legs within a connection. However, a connection might consist
 * solely of a transfer if it directly links two stops via walking.
 * <p>
 * Its times are as scheduled: those of the ride that times it are, see {@link Connection}.
 */
public interface Transfer extends Leg {

    OffsetDateTime getArrivalTime();

    OffsetDateTime getDepartureTime();

    /**
     * Retrieves when the transfer ends as expected: shifted as the ride that times it, see {@link Connection}.
     *
     * @return the expected end, or empty if that ride has no expected time at the stop or there is none
     */
    default Optional<OffsetDateTime> getExpectedArrivalTime() {
        return Optional.empty();
    }

    /**
     * Retrieves when the transfer starts as expected: shifted as the ride that times it, see {@link Connection}.
     *
     * @return the expected start, or empty if that ride has no expected time at the stop or there is none
     */
    default Optional<OffsetDateTime> getExpectedDepartureTime() {
        return Optional.empty();
    }

    Stop getSourceStop();

    Stop getTargetStop();

}
