package org.naviqore.raptor;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder(toBuilder = true)
public class QueryConfig {

    /**
     * The bit mask of all travel modes, see {@link #allowsTravelMode(int)}.
     */
    public static final long ALL_TRAVEL_MODES = -1L;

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
     * Whether the trips run as the realtime layer of the routing has them, if it has one, or as scheduled, see
     * {@link org.naviqore.raptor.router.RaptorRouter#withRealtime}.
     */
    @Builder.Default
    private final boolean realtime = true;

    /**
     * The travel modes whose trips a search rides, as a bit mask: bit i for the travel mode numbered i, from 0 to 63,
     * as the trip mask provider and the realtime layer number the travel modes of their trips. All by default.
     */
    @Builder.Default
    private final long travelModes = ALL_TRAVEL_MODES;

    private QueryConfig(int maximumWalkDuration, int minimumTransferDuration, int maximumTransfers,
                        int maximumTravelDuration, boolean wheelchairAccessible, boolean bikeAllowed,
                        boolean allowSourceTransfer, boolean allowTargetTransfer, boolean realtime, long travelModes) {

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

    /**
     * Whether a search rides the trips of a travel mode: whether its bit is set in the bit mask of the travel modes.
     *
     * @param travelMode the number of the travel mode, from 0 to 63.
     * @return true if it rides them.
     */
    public boolean allowsTravelMode(int travelMode) {
        return (travelModes & (1L << travelMode)) != 0;
    }
}