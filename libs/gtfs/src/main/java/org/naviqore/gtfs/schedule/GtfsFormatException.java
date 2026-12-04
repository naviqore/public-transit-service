package org.naviqore.gtfs.schedule;

import lombok.Getter;

import java.io.Serial;

/**
 * A field of a GTFS feed whose value does not follow the format GTFS specifies for it, such as a code written as
 * {@code 1.0} or a time that is not one. It fails the reading of the feed, whatever the file: a feed that does not
 * follow the format is not read in part.
 */
@Getter
public class GtfsFormatException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final String fileName;
    private final long recordNumber;
    private final String field;
    private final String value;

    GtfsFormatException(String fileName, long recordNumber, InvalidFieldException invalid) {
        super(String.format("Invalid %s '%s' in record %d of %s%s: %s", invalid.getField(), invalid.getValue(),
                recordNumber, fileName, invalid.getRecordId().isEmpty() ? "" : " (" + invalid.getRecordId() + ")",
                invalid.getReason()), invalid.getCause());
        this.fileName = fileName;
        this.recordNumber = recordNumber;
        this.field = invalid.getField();
        this.value = invalid.getValue();
    }

}
