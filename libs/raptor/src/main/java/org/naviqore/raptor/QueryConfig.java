package org.naviqore.raptor;

import lombok.Builder;
import lombok.Getter;

import java.util.EnumSet;

@Getter
@Builder(toBuilder = true)
public class QueryConfig {

    @Builder.Default
    private final int maximumWalkDuration = Integer.MAX_VALUE;
    @Builder.Default
    private final int minimumTransferDuration = 0;
    @Builder.Default
    private final int maximumTransfers = Integer.MAX_VALUE;
    @Builder.Default
    private final int maximumTravelDuration = Integer.MAX_VALUE;
    @Builder.Default
    private final boolean wheelchairAccessible = false;
    @Builder.Default
    private final boolean bikeAllowed = false;
    @Builder.Default
    private final boolean allowSourceTransfer = true;
    @Builder.Default
    private final boolean allowTargetTransfer = true;

    /**
     * Whether the trips run as the realtime update of the trip mask provider expects them, if it has one, or as
     * scheduled, see {@link org.naviqore.raptor.router.RaptorTripMaskProvider}.
     */
    @Builder.Default
    private final boolean realtime = true;

    @Builder.Default
    private final EnumSet<TravelMode> travelModes = EnumSet.allOf(TravelMode.class);

    private QueryConfig(int maximumWalkDuration, int minimumTransferDuration, int maximumTransfers,
                        int maximumTravelDuration, boolean wheelchairAccessible, boolean bikeAllowed,
                        boolean allowSourceTransfer, boolean allowTargetTransfer, boolean realtime,
                        EnumSet<TravelMode> travelModes) {

        if (maximumWalkDuration < 0) {
            throw new IllegalArgumentException("Maximum walk duration must be greater than or equal to 0.");
        }
        if (minimumTransferDuration < 0) {
            throw new IllegalArgumentException("Minimum transfer duration must be greater than or equal to 0.");
        }
        if (maximumTransfers < 0) {
            throw new IllegalArgumentException("Maximum transfers must be greater than or equal to 0.");
        }
        if (maximumTravelDuration <= 0) {
            throw new IllegalArgumentException("Maximum travel duration must be greater than 0.");
        }

        this.maximumWalkDuration = maximumWalkDuration;
        this.minimumTransferDuration = minimumTransferDuration;
        this.maximumTransfers = maximumTransfers;
        this.maximumTravelDuration = maximumTravelDuration;
        this.wheelchairAccessible = wheelchairAccessible;
        this.bikeAllowed = bikeAllowed;
        this.allowSourceTransfer = allowSourceTransfer;
        this.allowTargetTransfer = allowTargetTransfer;
        this.realtime = realtime;
        this.travelModes = travelModes;
    }

    public static QueryConfig defaults() {
        return builder().build();
    }

    public boolean needsTravelModeFiltering() {
        return travelModes.size() < TravelMode.values().length && !travelModes.isEmpty();
    }
}