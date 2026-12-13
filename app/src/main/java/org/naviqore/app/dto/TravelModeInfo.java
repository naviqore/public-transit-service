package org.naviqore.app.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.*;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@EqualsAndHashCode
@ToString
@Getter
@Schema(description = "A travel mode of the schedule.")
public class TravelModeInfo {

    @Schema(description = "ID of the travel mode, as travelModes of a routing request and travelMode of a route give it.")
    private final TravelMode id;

    @Schema(description = "Name of the travel mode, in English.")
    private final String name;

}
