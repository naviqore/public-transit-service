package org.naviqore.service.raptor.convert;

import org.junit.jupiter.api.Test;
import org.naviqore.raptor.QueryConfig;
import org.naviqore.timetable.model.Route;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.model.Trip;
import org.naviqore.timetable.type.TravelMode;
import org.naviqore.timetable.type.TravelModeCategory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

class TravelModeIndexTest {

    private static final TravelMode EXPRESS = new TravelMode("express", "Express train", TravelModeCategory.RAIL);
    private static final TravelMode BUS = new TravelMode("bus", "Bus", TravelModeCategory.BUS);
    private static final TravelMode BOAT = new TravelMode("boat", "Boat", TravelModeCategory.SHIP);
    private static final TravelMode TRAM = new TravelMode("tram", "Tram", TravelModeCategory.TRAM);

    private static Timetable timetable(List<TravelMode> listed, Route... routes) {
        Map<String, Route> routesById = new LinkedHashMap<>();
        for (Route route : routes) {
            routesById.put(route.getId(), route);
        }
        Timetable timetable = mock(Timetable.class);
        doReturn(listed).when(timetable).getTravelModes();
        doReturn(routesById).when(timetable).getRoutes();
        return timetable;
    }

    private static Route route(String id, TravelMode travelMode, boolean hasTrips) {
        Route route = mock(Route.class);
        doReturn(id).when(route).getId();
        doReturn(travelMode).when(route).getTravelMode();
        doReturn(hasTrips ? List.of(mock(Trip.class)) : List.of()).when(route).getTrips();
        return route;
    }

    private static List<TravelMode> numbered(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> new TravelMode("m" + i, "Mode " + i, TravelModeCategory.OTHER))
                .toList();
    }

    private static TravelModeIndex everyModeWithTrips(List<TravelMode> travelModes) {
        Route[] routes = travelModes.stream().map(mode -> route(mode.id(), mode, true)).toArray(Route[]::new);
        return new TravelModeIndex(timetable(travelModes, routes));
    }

    // the express train, bus and tram have trips, the boat has none
    private static TravelModeIndex index() {
        return new TravelModeIndex(
                timetable(List.of(EXPRESS, BUS, BOAT, TRAM), route("r1", TRAM, true), route("r2", EXPRESS, true),
                        route("r3", BOAT, false), route("r4", BUS, true), route("r5", TRAM, true)));
    }

    @Test
    void travelModes_areThoseWithTripsInTheOrderOfTheTimetable() {
        TravelModeIndex index = index();

        assertThat(index.getTravelModes()).containsExactly(EXPRESS, BUS, TRAM);
        assertThat(index.indexOf(EXPRESS)).isZero();
        assertThat(index.indexOf(BUS)).isOne();
        assertThat(index.indexOf(TRAM)).isEqualTo(2);
    }

    @Test
    void mask_hasTheBitsOfTheChosenTravelModes() {
        TravelModeIndex index = index();

        assertThat(index.getMask(Set.of("bus"))).isEqualTo(0b010);
        assertThat(index.getMask(Set.of("express", "tram"))).isEqualTo(0b101);
    }

    @Test
    void mask_ofNoneOrAllTravelModes_isAll() {
        TravelModeIndex index = index();

        assertThat(index.getMask(Set.of())).isEqualTo(QueryConfig.ALL_TRAVEL_MODES);
        assertThat(index.getMask(Set.of("express", "bus", "tram"))).isEqualTo(QueryConfig.ALL_TRAVEL_MODES);
    }

    @Test
    void mask_ofATravelModeWithoutTrips_isRejected() {
        TravelModeIndex index = index();

        assertThatThrownBy(() -> index.getMask(Set.of("boat"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("boat")
                .hasMessageContaining("express, bus, tram");
        assertThatThrownBy(() -> index.getMask(Set.of("BUS"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sixtyFourTravelModes_areNumbered() {
        List<TravelMode> travelModes = numbered(Long.SIZE);
        TravelModeIndex index = everyModeWithTrips(travelModes);

        assertThat(index.indexOf(travelModes.getLast())).isEqualTo(63);
        assertThat(index.getMask(Set.of("m63"))).isEqualTo(Long.MIN_VALUE);
        List<String> ids = travelModes.stream().map(TravelMode::id).toList();
        assertThat(index.getMask(ids)).isEqualTo(QueryConfig.ALL_TRAVEL_MODES);
    }

    @Test
    void moreThanSixtyFourTravelModes_areRejected() {
        List<TravelMode> travelModes = numbered(Long.SIZE + 1);

        assertThatThrownBy(() -> everyModeWithTrips(travelModes)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("65");
    }

    @Test
    void travelModeListedTwice_isRejected() {
        TravelMode otherBus = new TravelMode("bus", "Coach", TravelModeCategory.COACH);
        Timetable timetable = timetable(List.of(BUS, otherBus), route("r1", BUS, true));

        assertThatThrownBy(() -> new TravelModeIndex(timetable)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("bus");
    }

    @Test
    void routeOfAnUnlistedTravelMode_isRejected() {
        Timetable timetable = timetable(List.of(BUS), route("r1", TRAM, true));

        assertThatThrownBy(() -> new TravelModeIndex(timetable)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("r1")
                .hasMessageContaining("tram");
    }

}
