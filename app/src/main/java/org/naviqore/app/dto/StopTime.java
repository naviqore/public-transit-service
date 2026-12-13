package org.naviqore.app.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.*;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.OffsetDateTime;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@EqualsAndHashCode
@ToString
@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "The times a trip calls at a stop: as scheduled, and as expected if the trip has realtime data on the stop (see realtime of the trip).")
public class StopTime {

    @Schema(description = "The stop as scheduled, also where the realtime data has the trip call at another stop of its station, such as another platform.")
    private final Stop stop;

    @Schema(description = "When the trip arrives at the stop as scheduled, as an ISO-8601 date-time with offset.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private final OffsetDateTime arrivalTime;

    @Schema(description = "When the trip departs from the stop as scheduled, as an ISO-8601 date-time with offset.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private final OffsetDateTime departureTime;

    @Schema(description = "When the trip arrives at the stop as expected by its realtime data, as an ISO-8601 date-time with offset; absent if the trip has none, is canceled, its realtime data has nothing on the stop and does not move its times to keep them in order, or realtimeMode is SCHEDULED.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    @Nullable
    private final OffsetDateTime expectedArrivalTime;

    @Schema(description = "When the trip departs from the stop as expected by its realtime data, as an ISO-8601 date-time with offset; absent if the trip has none, is canceled, its realtime data has nothing on the stop and does not move its times to keep them in order, or realtimeMode is SCHEDULED.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    @Nullable
    private final OffsetDateTime expectedDepartureTime;

    @Schema(description = "Whether the trip skips the stop by its realtime data: passengers can neither board nor alight there.")
    private final boolean skipped;

}

