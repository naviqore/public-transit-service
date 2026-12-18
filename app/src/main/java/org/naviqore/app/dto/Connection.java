package org.naviqore.app.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.*;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * A connection: its legs, and the time it leaves the origin and reaches the destination, which at a location include
 * the access and egress time and a walk too short to be a leg of its own; as scheduled, and as expected where its first
 * or last ride has an expected time at the stop.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@EqualsAndHashCode
@ToString
@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "A connection from an origin to a destination. Its times are as scheduled, and as expected where its first or last ride has an expected time at the stop; with realtimeMode REALTIME, it is routed, ordered and limited by its expected times where it has them.")
public class Connection {

    @Schema(description = "The legs in the order they are traveled: rides and walks.")
    private final List<Leg> legs;

    @Schema(description = "When the connection leaves its origin as scheduled, as an ISO-8601 date-time with offset: from a location, before the walk to the first stop and the access time, also if the walk is too short to be a leg.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private final OffsetDateTime departureTime;

    @Schema(description = "When the connection reaches its destination as scheduled, as an ISO-8601 date-time with offset: at a location, after the egress time and the walk from the last stop, also if the walk is too short to be a leg.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private final OffsetDateTime arrivalTime;

    @Schema(description = "When the connection leaves its origin as expected, shifted as its first ride is expected to depart, as an ISO-8601 date-time with offset; absent if that ride has no expected departure time, as its trip has no realtime data or the data has nothing on the stop, or realtimeMode is SCHEDULED.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    @Nullable
    private final OffsetDateTime expectedDepartureTime;

    @Schema(description = "When the connection reaches its destination as expected, shifted as its last ride is expected to arrive, as an ISO-8601 date-time with offset; absent if that ride has no expected arrival time, as its trip has no realtime data or the data has nothing on the stop, or realtimeMode is SCHEDULED.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    @Nullable
    private final OffsetDateTime expectedArrivalTime;

}
