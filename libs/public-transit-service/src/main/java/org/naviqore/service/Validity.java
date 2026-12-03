package org.naviqore.service;

import java.time.LocalDate;
import java.time.OffsetDateTime;

public interface Validity {

    LocalDate getStartDate();

    LocalDate getEndDate();

    boolean isWithin(LocalDate date);

    /**
     * Checks if the date a time falls on in the time zone of the schedule lies within the validity, so that the same
     * instant is within it or not in whatever offset it is written. By default, the date is the one in the offset of
     * the time.
     *
     * @param dateTime the time to check
     * @return true if the date of the time lies within the validity, false otherwise
     */
    default boolean isWithin(OffsetDateTime dateTime) {
        return isWithin(dateTime.toLocalDate());
    }

}
