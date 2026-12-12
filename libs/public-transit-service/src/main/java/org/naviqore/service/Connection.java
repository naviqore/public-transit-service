package org.naviqore.service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * A connection in a public transit schedule, consisting of multiple public transit legs and walks.
 * <p>
 * Its times, and those of its legs, are as scheduled, also when it is routed with the realtime update of the schedule
 * (see {@link RealtimeMode#REALTIME}). Beside them are the expected times where a ride has a realtime update: a ride at
 * the expected times of its trip (see {@link StopTime}), and a walk shifted as the ride that times it: the ride it
 * leaves from as that arrives, else the ride it reaches as that departs, else the nearest ride before it, else the one
 * after it. The connection leaves the origin shifted as its first ride departs and reaches the destination shifted as
 * its last ride arrives. A connection is routed, and its time window and maximum travel duration apply, at its expected
 * times, else at its scheduled ones.
 */
public interface Connection {

    List<Leg> getLegs();

    /**
     * The time the connection leaves its origin: at a location, before the walk to the first stop and the access time,
     * also where the walk is too short to be a leg of its own. Its time window and maximum travel duration apply to
     * it.
     */
    OffsetDateTime getDepartureTime();

    /**
     * The time the connection reaches its destination: at a location, after the egress time and the walk from the last
     * stop, also where the walk is too short to be a leg of its own.
     */
    OffsetDateTime getArrivalTime();

    /**
     * The time the connection leaves its origin as expected: shifted as its first ride departs. That ride has no
     * expected departure if its trip has no realtime update or the update has nothing on the stop.
     *
     * @return the expected time, or empty if its first ride has no expected departure or it has no ride
     */
    default Optional<OffsetDateTime> getExpectedDepartureTime() {
        return Optional.empty();
    }

    /**
     * The time the connection reaches its destination as expected: shifted as its last ride arrives. That ride has no
     * expected arrival if its trip has no realtime update or the update has nothing on the stop.
     *
     * @return the expected time, or empty if its last ride has no expected arrival or it has no ride
     */
    default Optional<OffsetDateTime> getExpectedArrivalTime() {
        return Optional.empty();
    }

}
