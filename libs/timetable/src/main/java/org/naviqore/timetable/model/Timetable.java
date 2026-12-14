package org.naviqore.timetable.model;

import org.naviqore.timetable.type.TimeType;
import org.naviqore.timetable.type.TravelMode;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Public transit timetable: the stops, routes, trips, calendars and transfers of a schedule.
 * <p>
 * A schedule format provides its data through these interfaces, implemented by its own model, so the timetable is never
 * copied: the returned collections may be views whose elements are created when they are accessed. Implementations are
 * immutable and safe for concurrent reads.
 * <p>
 * Stops, routes, trips and calendars are identified by their IDs, which are unique within their kind; two instances
 * with the same ID are equal.
 */
public interface Timetable {

    Map<String, ? extends Calendar> getCalendars();

    Map<String, ? extends Stop> getStops();

    Map<String, ? extends Route> getRoutes();

    Map<String, ? extends Trip> getTrips();

    /**
     * Retrieves the travel modes of the timetable, in the order to list them in: each route has one of them, see
     * {@link Route#getTravelMode()}, and their ids are unique.
     *
     * @return the travel modes of the timetable
     */
    List<TravelMode> getTravelModes();

    /**
     * Retrieves the version of the timetable, as its source names it, such as the feed_version of a GTFS feed.
     *
     * @return the version, or empty if the source does not name it
     */
    default Optional<String> getVersion() {
        return Optional.empty();
    }

    /**
     * Retrieves the first date covered by the calendars of the timetable.
     *
     * @return the start date of the timetable
     */
    LocalDate getStartDate();

    /**
     * Retrieves the last date covered by the calendars of the timetable.
     *
     * @return the end date of the timetable
     */
    LocalDate getEndDate();

    /**
     * Checks if the trips of the timetable carry wheelchair accessibility information.
     *
     * @return true if at least one trip has known wheelchair accessibility, false otherwise
     */
    boolean hasTripAccessibilityInformation();

    /**
     * Checks if the trips of the timetable carry bike information.
     *
     * @return true if at least one trip has known bike information, false otherwise
     */
    boolean hasTripBikeInformation();

    /**
     * Retrieves all stop times for a specific stop within a physical time window [from, to), each on the service day on
     * which it falls into the window.
     * <p>
     * A stop time is included if its departure or arrival, depending on the time type, falls into the window on any
     * service day its trip runs, once for each such day, for trips of arbitrary durations (>24h) and in the time zone
     * of their agency.
     *
     * @param stopId   unique identifier of the stop
     * @param from     inclusive start of the physical window
     * @param to       exclusive end of the physical window
     * @param timeType whether to evaluate departure or arrival times
     * @return chronologically sorted list of matching stop times on their service days
     */
    List<? extends StopTimeOnServiceDay<?>> getStopTimes(String stopId, OffsetDateTime from, OffsetDateTime to,
                                                         TimeType timeType);

    /**
     * Retrieves all stops for a given stop, including child stops if the stop has any.
     *
     * @param stopId the identifier of the stop
     * @return a list of stops including the stop itself and its children
     */
    List<? extends Stop> getStopWithChildren(String stopId);

}
