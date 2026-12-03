package org.naviqore.service.raptor;

import lombok.*;
import org.naviqore.service.Stop;
import org.naviqore.service.StopTime;
import org.naviqore.service.Trip;

import java.time.OffsetDateTime;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Getter
@ToString(exclude = "trip")
@EqualsAndHashCode
public class RaptorServiceStopTime implements StopTime {

    private final Stop stop;
    private final OffsetDateTime arrivalTime;
    private final OffsetDateTime departureTime;
    private final OffsetDateTime scheduledArrivalTime;
    private final OffsetDateTime scheduledDepartureTime;
    private final boolean skipped;
    @Setter(AccessLevel.PACKAGE)
    // cyclical dependency, therefore avoid serialization and use in toString representation; set by the trip
    @SuppressWarnings("NullAway.Init")
    private transient Trip trip;

}
