package org.naviqore.service.raptor;

import lombok.*;
import org.jspecify.annotations.Nullable;
import org.naviqore.service.Connection;
import org.naviqore.service.Leg;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * A connection with the time it leaves the origin and reaches the destination, which include the access and egress time
 * and a first or last walk too short to be a leg of its own: as scheduled, and as expected if its first or last ride
 * has a realtime update.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Getter
@ToString
@EqualsAndHashCode
public class RaptorServiceConnection implements Connection {

    private final List<Leg> legs;
    private final OffsetDateTime departureTime;
    private final OffsetDateTime arrivalTime;
    @Getter(AccessLevel.NONE)
    private final @Nullable OffsetDateTime expectedDepartureTime;
    @Getter(AccessLevel.NONE)
    private final @Nullable OffsetDateTime expectedArrivalTime;

    @Override
    public Optional<OffsetDateTime> getExpectedDepartureTime() {
        return Optional.ofNullable(expectedDepartureTime);
    }

    @Override
    public Optional<OffsetDateTime> getExpectedArrivalTime() {
        return Optional.ofNullable(expectedArrivalTime);
    }

}
