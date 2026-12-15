package org.naviqore.service.raptor;

import lombok.*;
import org.jspecify.annotations.Nullable;
import org.naviqore.service.Stop;
import org.naviqore.service.StopTime;
import org.naviqore.service.Trip;

import java.time.OffsetDateTime;
import java.util.Optional;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Getter
@ToString(exclude = "trip")
@EqualsAndHashCode
public class RaptorServiceStopTime implements StopTime {

    private final Stop stop;
    private final OffsetDateTime arrivalTime;
    private final OffsetDateTime departureTime;
    @Getter(AccessLevel.NONE)
    private final @Nullable OffsetDateTime expectedArrivalTime;
    @Getter(AccessLevel.NONE)
    private final @Nullable OffsetDateTime expectedDepartureTime;
    private final boolean skipped;
    @Setter(AccessLevel.PACKAGE)
    // cyclical dependency, therefore avoid serialization and use in toString representation; set by the trip
    @SuppressWarnings("NullAway.Init")
    private transient Trip trip;

    @Override
    public Optional<OffsetDateTime> getExpectedArrivalTime() {
        return Optional.ofNullable(expectedArrivalTime);
    }

    @Override
    public Optional<OffsetDateTime> getExpectedDepartureTime() {
        return Optional.ofNullable(expectedDepartureTime);
    }

}
