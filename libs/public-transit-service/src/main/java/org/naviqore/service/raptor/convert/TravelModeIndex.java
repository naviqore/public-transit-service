package org.naviqore.service.raptor.convert;

import org.naviqore.raptor.QueryConfig;
import org.naviqore.timetable.model.Route;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.type.TravelMode;

import java.util.*;
import java.util.stream.Collectors;

/**
 * The travel modes of the routes with trips of a timetable, which are the routes the router knows, numbered from 0 in
 * the order of the timetable: the trip mask provider and the realtime layer tell the router the number of the travel
 * mode of each trip, and a query the bit mask of the numbers of the travel modes it rides, see
 * {@link QueryConfig#allowsTravelMode(int)}. The bit mask has a bit for each of at most 64 travel modes.
 */
public final class TravelModeIndex {

    private final List<TravelMode> travelModes;
    private final Map<String, Integer> indices;
    // the bit mask of all travel modes, which a query that chooses them all is given as QueryConfig.ALL_TRAVEL_MODES
    private final long all;

    /**
     * Numbers the travel modes of the routes with trips of a timetable.
     *
     * @param timetable the timetable.
     * @throws IllegalArgumentException if the timetable lists a travel mode twice, if a route has a travel mode the
     *                                  timetable does not list, or if the routes with trips have more than 64 travel
     *                                  modes.
     */
    public TravelModeIndex(Timetable timetable) {
        List<TravelMode> listed = timetable.getTravelModes();
        Map<String, Integer> positions = HashMap.newHashMap(listed.size());
        for (TravelMode travelMode : listed) {
            if (positions.put(travelMode.id(), positions.size()) != null) {
                throw new IllegalArgumentException("The timetable lists travel mode " + travelMode.id() + " twice.");
            }
        }

        boolean[] used = new boolean[listed.size()];
        for (Route route : timetable.getRoutes().values()) {
            if (route.getTrips().isEmpty()) {
                continue;
            }
            String id = route.getTravelMode().id();
            Integer position = positions.get(id);
            if (position == null) {
                throw new IllegalArgumentException("Route " + route.getId() + " has unlisted travel mode " + id + ".");
            }
            used[position] = true;
        }

        List<TravelMode> travelModes = new ArrayList<>();
        for (int position = 0; position < used.length; position++) {
            if (used[position]) {
                travelModes.add(listed.get(position));
            }
        }
        if (travelModes.size() > Long.SIZE) {
            throw new IllegalArgumentException("The router takes at most 64 travel modes, not " + travelModes.size());
        }

        Map<String, Integer> indices = HashMap.newHashMap(travelModes.size());
        for (int index = 0; index < travelModes.size(); index++) {
            indices.put(travelModes.get(index).id(), index);
        }
        this.travelModes = List.copyOf(travelModes);
        this.indices = Map.copyOf(indices);
        this.all = travelModes.size() == Long.SIZE ? QueryConfig.ALL_TRAVEL_MODES : (1L << travelModes.size()) - 1;
    }

    /**
     * Gets the travel modes of the routes with trips, in the order of the timetable, each at its number.
     *
     * @return the travel modes
     */
    public List<TravelMode> getTravelModes() {
        return travelModes;
    }

    /**
     * Gets the number of the travel mode of a route with trips.
     *
     * @param travelMode the travel mode.
     * @return its number, from 0 to 63.
     */
    public int indexOf(TravelMode travelMode) {
        return Objects.requireNonNull(indices.get(travelMode.id()));
    }

    /**
     * Gets the bit mask of travel modes chosen by their ids. No travel modes are all, and all are given as
     * {@link QueryConfig#ALL_TRAVEL_MODES}, so that the router caches the stop times of a query that chooses them all
     * as those of a query that chooses none.
     *
     * @param ids the ids of the travel modes.
     * @return the bit mask of their numbers.
     * @throws IllegalArgumentException if an id is not the id of a travel mode of the routes with trips.
     */
    public long getMask(Collection<String> ids) {
        long mask = 0;
        for (String id : ids) {
            Integer index = indices.get(id);
            if (index == null) {
                String known = travelModes.stream().map(TravelMode::id).collect(Collectors.joining(", "));
                throw new IllegalArgumentException("Unknown travel mode " + id + ", the schedule has " + known + ".");
            }
            mask |= 1L << index;
        }

        return ids.isEmpty() || mask == all ? QueryConfig.ALL_TRAVEL_MODES : mask;
    }

}
