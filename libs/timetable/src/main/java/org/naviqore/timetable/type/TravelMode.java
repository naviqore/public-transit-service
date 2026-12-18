package org.naviqore.timetable.type;

/**
 * A travel mode of a timetable, such as bus or express train: each timetable lists its own, and each route has one of
 * them, see {@link org.naviqore.timetable.model.Timetable#getTravelModes()}.
 *
 * @param id       the id of the travel mode, unique in its timetable, by which a query chooses it.
 * @param name     the name of the travel mode, in the language of the timetable.
 * @param category the category of the travel mode.
 */
public record TravelMode(String id, String name, TravelModeCategory category) {

    public TravelMode {
        if (id.isBlank()) {
            throw new IllegalArgumentException("The id of a travel mode must not be blank.");
        }
    }
}
