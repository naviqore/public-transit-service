package org.naviqore.timetable.model;

import java.time.LocalDate;

/**
 * A stop time on a service day its trip runs on: its times count from noon minus 12 hours of that day.
 *
 * @param <T>        the type of the stop times of the timetable
 * @param stopTime   the stop time
 * @param serviceDay the service day
 */
public record StopTimeOnServiceDay<T extends StopTime>(T stopTime, LocalDate serviceDay) {
}
