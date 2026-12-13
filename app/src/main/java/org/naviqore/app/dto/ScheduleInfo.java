package org.naviqore.app.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.ToString;

import java.util.List;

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

    @Schema(description = "The travel modes of the routes of the schedule that have trips, each once; a routing request for other travel modes alone finds no trips.")
    final List<TravelModeInfo> travelModes;

    @Schema(description = "The dates the schedule covers.")
    final ScheduleValidity scheduleValidity;

}
