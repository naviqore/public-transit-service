package org.naviqore.app.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.ToString;
import org.jspecify.annotations.Nullable;

import java.time.OffsetDateTime;
import java.util.List;

@RequiredArgsConstructor
@ToString
@Getter
@Schema(description = "What the schedule tells, the dates it covers, and the data the service answers with.")
public class ScheduleInfo {

    @Schema(description = "Whether the schedule tells which trips are accessible by wheelchair; if not, wheelchairAccessible of each trip is false.")
    final boolean hasWheelchairAccessible;

    @Schema(description = "Whether the schedule tells which trips allow bikes; if not, bikeAllowed of each trip is false.")
    final boolean hasBikeAllowed;

    @Schema(description = "Whether the schedule tells the travel mode of each route.")
    final boolean hasTravelModes;

    @Schema(description = "The travel modes of the routes with trips, in the order of the schedule: travelModes of a routing request chooses among them by their ids.")
    final List<TravelMode> travelModes;

    @Schema(description = "The dates the schedule covers.")
    final ScheduleValidity scheduleValidity;

    @Schema(description = "The version of the schedule, the feed_version of its GTFS feed; absent if the feed does not name it.")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Nullable
    final String scheduleVersion;

    @Schema(description = "When the service loaded the schedule, as an ISO-8601 date-time with offset; absent if the service does not tell.")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Nullable
    final OffsetDateTime scheduleLoadedAt;

    @Schema(description = "When the realtime feed created the update the service answers with, the timestamp of the feed, as an ISO-8601 date-time with offset; absent if it answers with the schedule alone.")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Nullable
    final OffsetDateTime realtimeUpdatedAt;

}
