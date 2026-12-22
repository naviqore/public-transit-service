package org.naviqore.service;

/**
 * A travel mode of the schedule, such as bus or express train, see
 * {@link ScheduleInformationService#getTravelModes()}.
 *
 * @param id       the id of the travel mode, by which a query chooses it.
 * @param name     the name of the travel mode, in the language of the schedule.
 * @param category the category of the travel mode.
 */
public record TravelMode(String id, String name, TravelModeCategory category) {
}
