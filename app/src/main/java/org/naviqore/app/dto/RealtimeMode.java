package org.naviqore.app.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Whether to answer with the realtime data, if the service has any (see realtimeTimestamp of GET /schedule), or as scheduled.")
public enum RealtimeMode {

    @Schema(description = "Route and list the trips as their realtime data expects them, and give the expected times beside the scheduled ones; as scheduled if the service has no realtime data.") REALTIME,

    @Schema(description = "Route and list the trips as scheduled, without expected times.") OFF

}
