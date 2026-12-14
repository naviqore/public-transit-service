package org.naviqore.gtfs.schedule.type;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.naviqore.timetable.type.TravelMode;
import org.naviqore.timetable.type.TravelModeCategory;

import java.util.List;

/**
 * The travel modes of a GTFS schedule, one for each group of route types: a route type is mapped to a default route
 * type by {@link RouteTypeMapper}, and the default route types to these travel modes, see {@link #of(RouteType)}.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class GtfsTravelModes {

    public static final TravelMode BUS = new TravelMode("BUS", "Bus", TravelModeCategory.BUS);
    public static final TravelMode TRAM = new TravelMode("TRAM", "Tram", TravelModeCategory.TRAM);
    public static final TravelMode RAIL = new TravelMode("RAIL", "Rail", TravelModeCategory.RAIL);
    public static final TravelMode SHIP = new TravelMode("SHIP", "Ship", TravelModeCategory.SHIP);
    public static final TravelMode SUBWAY = new TravelMode("SUBWAY", "Subway", TravelModeCategory.SUBWAY);
    public static final TravelMode AERIAL_LIFT = new TravelMode("AERIAL_LIFT", "Aerial lift",
            TravelModeCategory.AERIAL_LIFT);
    public static final TravelMode FUNICULAR = new TravelMode("FUNICULAR", "Funicular", TravelModeCategory.FUNICULAR);

    /**
     * All travel modes of a GTFS schedule, in the order to list them in.
     */
    public static final List<TravelMode> ALL = List.of(BUS, TRAM, RAIL, SHIP, SUBWAY, AERIAL_LIFT, FUNICULAR);

    /**
     * Gets the travel mode of a route type.
     *
     * @param routeType the route type.
     * @return the travel mode.
     */
    public static TravelMode of(RouteType routeType) {
        return switch (RouteTypeMapper.map(routeType)) {
            case BUS, TROLLEYBUS -> BUS;
            case TRAM, CABLE_TRAM -> TRAM;
            case RAIL, MONORAIL -> RAIL;
            case FERRY -> SHIP;
            case SUBWAY -> SUBWAY;
            case AERIAL_LIFT -> AERIAL_LIFT;
            case FUNICULAR -> FUNICULAR;
        };
    }
}
