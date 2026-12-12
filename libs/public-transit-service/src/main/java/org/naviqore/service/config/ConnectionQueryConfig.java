package org.naviqore.service.config;

import lombok.Builder;
import lombok.Value;
import org.naviqore.service.RealtimeMode;
import org.naviqore.service.TravelMode;

import java.util.EnumSet;

@Builder(toBuilder = true)
@Value
public class ConnectionQueryConfig {

    /**
     * The time window in seconds after the time of a departure query (before the time of an arrival query), in which
     * connections leave (arrive), or 0 for none. See {@link org.naviqore.service.ConnectionRoutingService}.
     */
    @Builder.Default
    int timeWindowDuration = 0;

    @Builder.Default
    int maximumWalkDuration = Integer.MAX_VALUE;

    @Builder.Default
    int minimumTransferDuration = 0;

    @Builder.Default
    int maximumTransfers = Integer.MAX_VALUE;

    /**
     * The longest travel time of a connection in seconds, from leaving the origin to reaching the destination. See
     * {@link org.naviqore.service.ConnectionRoutingService} for what a query finds within it.
     */
    @Builder.Default
    int maximumTravelDuration = Integer.MAX_VALUE;

    @Builder.Default
    boolean wheelchairAccessible = false;

    @Builder.Default
    boolean bikeAllowed = false;

    @Builder.Default
    EnumSet<TravelMode> travelModes = EnumSet.allOf(TravelMode.class);

    /**
     * Whether the connections are routed with the realtime update of the schedule, if the service has one, or as
     * scheduled. See {@link RealtimeMode}.
     */
    @Builder.Default
    RealtimeMode realtimeMode = RealtimeMode.REALTIME;

    public static ConnectionQueryConfig defaults() {
        return builder().build();
    }

}
