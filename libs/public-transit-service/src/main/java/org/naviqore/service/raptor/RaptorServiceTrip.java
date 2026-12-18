package org.naviqore.service.raptor;

import lombok.*;
import org.naviqore.service.Route;
import org.naviqore.service.StopTime;
import org.naviqore.service.Trip;

import java.time.ZoneId;
import java.util.List;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Getter
@ToString
@EqualsAndHashCode
public class RaptorServiceTrip implements Trip {

    private final String id;
    private final String headSign;
    private final Route route;
    private final List<StopTime> stopTimes;
    private final boolean bikeAllowed;
    private final boolean wheelchairAccessible;
    private final boolean realtime;
    private final boolean canceled;
    // the zone of its agency, whose clock gives its times
    @Getter(AccessLevel.PACKAGE)
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private final ZoneId zoneId;

}
