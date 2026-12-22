package org.naviqore.app.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.*;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@EqualsAndHashCode
@ToString
@Getter
@Schema(description = "A travel mode of the schedule, such as bus or express train; GET /schedule lists those of the schedule.")
public class TravelMode {

    @Schema(description = "ID of the travel mode, by which travelModes of a routing request chooses it.", example = "BUS")
    private final String id;

    @Schema(description = "Name of the travel mode, in the language of the schedule.", example = "Bus")
    private final String name;

    @Schema(description = "Category of the travel mode.")
    private final TravelModeCategory category;

}
