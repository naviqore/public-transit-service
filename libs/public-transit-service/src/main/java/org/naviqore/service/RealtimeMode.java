package org.naviqore.service;

/**
 * Whether a query is answered with the realtime update of the schedule, if the service has one, or with the schedule
 * alone. See {@link PublicTransitService}.
 */
public enum RealtimeMode {

    /**
     * Routes and lists the trips as the realtime update expects them: a trip runs at its expected times, a canceled
     * trip not at all, and a skipped stop is neither boarded nor left. The times of a trip with realtime data are given
     * as scheduled and as expected. Without a realtime update, the query is answered as scheduled.
     */
    REALTIME,

    /**
     * Routes and lists the trips as scheduled, and gives no expected times.
     */
    OFF

}
