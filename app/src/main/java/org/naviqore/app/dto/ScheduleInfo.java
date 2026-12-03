package org.naviqore.app.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.ToString;
import org.jspecify.annotations.Nullable;

import java.time.OffsetDateTime;

@RequiredArgsConstructor
@ToString
@Getter
@Schema(description = "What the schedule tells, and the dates it covers.")
public class ScheduleInfo {

    @Schema(description = "Whether the schedule tells which trips are accessible by wheelchair; if not, wheelchairAccessible of each trip is false.")
    final boolean hasWheelchairAccessible;

    @Schema(description = "Whether the schedule tells which trips allow bikes; if not, bikeAllowed of each trip is false.")
    final boolean hasBikeAllowed;

    @Schema(description = "Whether the schedule tells the travel mode of each route.")
    final boolean hasTravelModes;

    @Schema(description = "The dates the schedule covers.")
    final ScheduleValidity scheduleValidity;

    @Schema(description = "When the realtime feed reported the data the service answers with, as an ISO-8601 date-time with offset; absent if it answers with the schedule alone.")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Nullable
    final OffsetDateTime realtimeTimestamp;

}
