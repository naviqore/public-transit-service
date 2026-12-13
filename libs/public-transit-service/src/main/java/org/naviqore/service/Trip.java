package org.naviqore.service;

import java.util.List;

/**
 * A trip starts on a public transit route and follows its stop sequence.
 * <p>
 * Note: There can be trips with different stop sequences which belong to the same route.
 */
public interface Trip {

    String getId();

    String getHeadSign();

    Route getRoute();

    List<StopTime> getStopTimes();

    boolean isWheelchairAccessible();

    boolean isBikeAllowed();

    /**
     * Checks if the trip has a realtime update on its service day: its stop times are expected at times of their own,
     * which may be the scheduled ones, or it is canceled. Never with {@link RealtimeMode#SCHEDULED}.
     *
     * @return true if the trip has a realtime update, false if it runs as scheduled
     */
    default boolean isRealtime() {
        return false;
    }

    /**
     * Checks if the trip is canceled on its service day by its realtime update.
     *
     * @return true if the trip does not run, false otherwise
     */
    default boolean isCanceled() {
        return false;
    }

}
