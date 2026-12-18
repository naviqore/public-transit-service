package org.naviqore.app.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The category of a travel mode, after the vehicle modes of Transmodel: the kind of vehicle, by which a client chooses icons, and filters across schedules whose travel modes differ. OTHER for a vehicle of none of the other categories.")
public enum TravelModeCategory {
    BUS,
    TRAM,
    RAIL,
    SHIP,
    SUBWAY,
    AERIAL_LIFT,
    FUNICULAR,
    COACH,
    AIR,
    OTHER,
}
