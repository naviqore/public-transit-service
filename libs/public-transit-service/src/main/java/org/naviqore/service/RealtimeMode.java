package org.naviqore.service;

/**
 * Whether a query is answered with the realtime update of the schedule, if the service has one, or with the schedule
 * alone. A service with a realtime update answers every query with it by default, see {@link #REALTIME}; a query sets
 * {@link #SCHEDULED} to leave it out. See {@link PublicTransitService}.
 */
public enum RealtimeMode {

    /**
     * The default. Routes and lists the trips as the realtime update expects them: a trip runs at its expected times, a
     * canceled trip not at all, and a skipped stop is neither boarded nor left. The times of a trip with realtime data
     * are given as scheduled and as expected. Without a realtime update, the query is answered as scheduled.
     */
    REALTIME,

    /**
     * Answers as if the service had no realtime update: routes and lists the trips at their scheduled times, canceled
     * trips and skipped stops included, and gives no expected times, so a connection may not work in reality.
     */
    SCHEDULED

}
