package org.naviqore.app.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.*;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.OffsetDateTime;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@EqualsAndHashCode
@ToString
@Getter
@Schema(description = "The times a trip calls at a stop: as expected, by the realtime data of the trip if it has any (see realtime of the trip), and as scheduled.")
public class StopTime {

    @Schema(description = "The stop.")
    private final Stop stop;

    @Schema(description = "When the trip arrives at the stop as expected, else as scheduled, as an ISO-8601 date-time with offset.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private final OffsetDateTime arrivalTime;

    @Schema(description = "When the trip departs from the stop as expected, else as scheduled, as an ISO-8601 date-time with offset.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private final OffsetDateTime departureTime;

    @Schema(description = "When the trip arrives at the stop as scheduled, as an ISO-8601 date-time with offset.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private final OffsetDateTime scheduledArrivalTime;

    @Schema(description = "When the trip departs from the stop as scheduled, as an ISO-8601 date-time with offset.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private final OffsetDateTime scheduledDepartureTime;

    @Schema(description = "Whether the trip skips the stop by its realtime data: passengers can neither board nor alight there.")
    private final boolean skipped;

}

