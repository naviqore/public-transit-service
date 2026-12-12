package org.naviqore.service;

import org.naviqore.utils.spatial.GeoCoordinate;

import java.time.OffsetDateTime;
import java.util.Optional;

/**
 * A walk at either end of a connection, or between two locations. Its times are as scheduled: those of the ride that
 * times it are, see {@link Connection}.
 */
public interface Walk extends Leg {

    WalkType getWalkType();

    OffsetDateTime getDepartureTime();

    OffsetDateTime getArrivalTime();

    /**
     * Retrieves when the walk starts as expected: shifted as the ride that times it, see {@link Connection}.
     *
     * @return the expected start, or empty if that ride has no expected time at the stop or there is none
     */
    default Optional<OffsetDateTime> getExpectedDepartureTime() {
        return Optional.empty();
    }

    /**
     * Retrieves when the walk ends as expected: shifted as the ride that times it, see {@link Connection}.
     *
     * @return the expected end, or empty if that ride has no expected time at the stop or there is none
     */
    default Optional<OffsetDateTime> getExpectedArrivalTime() {
        return Optional.empty();
    }

    GeoCoordinate getSourceLocation();

    GeoCoordinate getTargetLocation();

    /**
     * The source or target stop of a first or last mile walk or none if it is a direct walk.
     */
    Optional<Stop> getStop();

}
