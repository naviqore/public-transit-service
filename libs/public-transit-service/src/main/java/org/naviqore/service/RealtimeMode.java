package org.naviqore.service;

/**
 * Whether a query is answered with the realtime update of the schedule, if the service has one, or with the schedule
 * alone. A service with a realtime update answers every query with it by default, see {@link #REALTIME}; a query sets
 * {@link #SCHEDULED} to leave it out. See {@link PublicTransitService}.
 */
public enum RealtimeMode {

    /**
     * The default. Routes with the realtime update: at the expected times of the trips, not on a canceled trip, and
     * neither boarding nor alighting at a skipped stop; lists the stop times of a stop by their expected times, those
     * of a canceled trip at their scheduled times and those of a deleted one not at all. The times of a trip with
     * realtime data are given as scheduled and as expected. Without a realtime update, the query is answered as
     * scheduled.
     */
    REALTIME,

    /**
     * Answers as if the service had no realtime update: routes and lists the trips at their scheduled times, canceled
     * trips and skipped stops included, and gives no expected times, so a connection may not work in reality.
     */
    SCHEDULED

}
