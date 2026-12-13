package org.naviqore.app.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Whether to answer with the realtime data of the service or from the timetable alone. A service with a realtime feed applies it to every query by default (REALTIME); SCHEDULED leaves it out for one query.")
public enum RealtimeMode {

    @Schema(description = "The default. Answer with the realtime data of the service: route at the expected times of the trips, not on canceled trips, and without boarding or alighting at skipped stops; list the stop times of a stop by their expected times, those of a canceled trip at their scheduled times and those of a deleted one not at all; give the expected times beside the scheduled ones. As scheduled if the service has no realtime data (see realtimeUpdatedAt of GET /schedule).") REALTIME,

    @Schema(description = "Answer from the timetable alone, as if the service had no realtime data: route and list the trips at their scheduled times, canceled ones and skipped stops included, without expected times; a connection may then not work in reality.") SCHEDULED

}
