package org.naviqore.timetable.type;

import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.time.*;

/**
 * ServiceDayTime handles the time values of a service day using the "noon minus 12h" reference of GTFS.
 * <p>
 * According to the <a href="https://gtfs.org/documentation/schedule/reference/">GTFS Reference</a>: "The time is
 * measured from 'noon minus 12h' of the service day (effectively midnight except for days on which daylight savings
 * time changes occur)."
 * <p>
 * This implementation strictly follows the specification by anchoring the service day at 12:00 PM local time and
 * subtracting 12 physical hours to find the start of the service day. GTFS seconds are then added as a physical
 * duration from this anchor. This ensures that the resulting time matches the local wall-clock shown at the transit
 * location.
 *
 * @author munterfi
 */
@EqualsAndHashCode
@Getter
public final class ServiceDayTime implements Comparable<ServiceDayTime> {

    public static final int HOURS_IN_DAY = 24;
    public static final int MINUTES_IN_HOUR = 60;
    public static final int SECONDS_IN_MINUTE = 60;
    public static final int SECONDS_IN_HOUR = MINUTES_IN_HOUR * SECONDS_IN_MINUTE;

    private final int totalSeconds;

    public ServiceDayTime(int seconds) {
        if (seconds < 0) {
            throw new IllegalArgumentException("Seconds cannot be negative.");
        }
        this.totalSeconds = seconds;
    }

    public ServiceDayTime(int hours, int minutes, int seconds) {
        if (hours < 0) {
            throw new IllegalArgumentException("Hours cannot be negative.");
        }
        if (minutes < 0 || minutes >= MINUTES_IN_HOUR) {
            throw new IllegalArgumentException("Minutes must be between 0 and 59 inclusive");
        }
        if (seconds < 0 || seconds >= SECONDS_IN_MINUTE) {
            throw new IllegalArgumentException("Seconds must be between 0 and 59 inclusive");
        }
        this.totalSeconds = seconds + SECONDS_IN_MINUTE * minutes + SECONDS_IN_HOUR * hours;
    }

    /**
     * Parses a time of the service day as GTFS writes it, HH:MM:SS or H:MM:SS, whose hours may pass 24.
     *
     * @throws IllegalArgumentException if the text is not such a time
     */
    public static ServiceDayTime parse(String timeString) {
        int colon = timeString.indexOf(':');
        // one to three digits of hours, then two of minutes and two of seconds
        if (colon < 1 || colon > 3 || timeString.length() != colon + 6 || timeString.charAt(colon + 3) != ':') {
            throw notATime(timeString);
        }
        return new ServiceDayTime(digits(timeString, 0, colon), digits(timeString, colon + 1, colon + 3),
                digits(timeString, colon + 4, colon + 6));
    }

    private static int digits(String timeString, int start, int end) {
        int value = 0;
        for (int i = start; i < end; i++) {
            char c = timeString.charAt(i);
            if (c < '0' || c > '9') {
                throw notATime(timeString);
            }
            value = value * 10 + c - '0';
        }
        return value;
    }

    private static IllegalArgumentException notATime(String timeString) {
        return new IllegalArgumentException("Time " + timeString + " is not of the form HH:MM:SS");
    }

    /**
     * Converts the service day seconds to a ZonedDateTime using the "noon minus 12h" rule. This method is DST-safe and
     * ensures wall-clock consistency.
     *
     * @param date The service date (calendar date).
     * @param zone The timezone of the agency.
     * @return ZonedDateTime representing the scheduled time at the local clock.
     */
    public ZonedDateTime toZonedDateTime(LocalDate date, ZoneId zone) {
        // service day seconds anchor point
        ZonedDateTime noon = date.atTime(12, 0).atZone(zone);
        ZonedDateTime serviceDayAnchor = noon.minusHours(12);

        // add physical duration from anchor
        return serviceDayAnchor.plusSeconds(totalSeconds);
    }

    /**
     * Converts to OffsetDateTime for use in REST APIs (ISO 8601).
     */
    public OffsetDateTime toOffsetDateTime(LocalDate date, ZoneId zone) {
        return toZonedDateTime(date, zone).toOffsetDateTime();
    }

    /**
     * Returns the LocalTime representation (modulo 24h).
     */
    public LocalTime toLocalTime() {
        int hours = totalSeconds / SECONDS_IN_HOUR;
        int minutes = (totalSeconds % SECONDS_IN_HOUR) / SECONDS_IN_MINUTE;
        int seconds = totalSeconds % SECONDS_IN_MINUTE;
        return LocalTime.of(hours % HOURS_IN_DAY, minutes, seconds);
    }

    @Override
    public int compareTo(ServiceDayTime o) {
        return Integer.compare(totalSeconds, o.totalSeconds);
    }

    @Override
    public String toString() {
        int hours = totalSeconds / SECONDS_IN_HOUR;
        int minutes = (totalSeconds % SECONDS_IN_HOUR) / SECONDS_IN_MINUTE;
        int seconds = totalSeconds % SECONDS_IN_MINUTE;
        return String.format("%02d:%02d:%02d", hours, minutes, seconds);
    }
}