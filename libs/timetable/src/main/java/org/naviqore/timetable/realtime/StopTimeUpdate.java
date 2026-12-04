package org.naviqore.timetable.realtime;

import org.naviqore.timetable.type.ServiceDayTime;

/**
 * The times a trip is expected to call at a stop, counted from noon minus 12 hours of its service day as the scheduled
 * times are, and whether it skips the stop: then passengers can neither board nor alight there, and the times only keep
 * the trip in order.
 *
 * @param arrival   the expected arrival.
 * @param departure the expected departure, not before the arrival.
 * @param skipped   whether the trip skips the stop.
 */
public record StopTimeUpdate(ServiceDayTime arrival, ServiceDayTime departure, boolean skipped) {

    public StopTimeUpdate {
        if (arrival.compareTo(departure) > 0) {
            throw new IllegalArgumentException("Arrival " + arrival + " is after departure " + departure + ".");
        }
    }

}
