package org.naviqore.gtfs.schedule;

import lombok.Getter;

import java.io.Serial;
import java.util.Objects;

/**
 * A value of a field that does not follow the format GTFS specifies for it, raised while a record is read and turned
 * into a {@link GtfsFormatException} naming the file and the record when the record is added.
 */
@Getter
class InvalidFieldException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final String field;
    private final String value;
    private final String reason;
    private final String recordId;

    InvalidFieldException(String field, String value, RuntimeException cause) {
        this(field, value, String.valueOf(cause.getMessage()), "", cause);
    }

    private InvalidFieldException(String field, String value, String reason, String recordId, Throwable cause) {
        super(String.format("Invalid %s '%s': %s", field, value, reason), cause);
        this.field = field;
        this.value = value;
        this.reason = reason;
        this.recordId = recordId;
    }

    /**
     * This failure, of the record the fields given identify, such as {@code stop_id=8503000}.
     */
    InvalidFieldException of(String id) {
        return new InvalidFieldException(field, value, reason, id, Objects.requireNonNull(getCause()));
    }

}
