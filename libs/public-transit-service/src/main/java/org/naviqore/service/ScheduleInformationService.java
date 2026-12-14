package org.naviqore.service;

import org.naviqore.service.exception.RouteNotFoundException;
import org.naviqore.service.exception.StopNotFoundException;
import org.naviqore.service.exception.TripNotActiveException;
import org.naviqore.service.exception.TripNotFoundException;
import org.naviqore.utils.spatial.GeoCoordinate;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Random;

public interface ScheduleInformationService {

    /**
     * Retrieves the validity period of the schedule.
     *
     * @return the validity period during which the schedule is considered valid
     */
    Validity getValidity();

    /**
     * Retrieves the version of the schedule, as its feed names it, such as the feed_version of a GTFS feed.
     *
     * @return the version, or empty if the feed does not name it
     */
    default Optional<String> getScheduleVersion() {
        return Optional.empty();
    }

    /**
     * Retrieves when the service loaded its schedule.
     *
     * @return the instant the schedule was loaded, or empty if the service does not tell
     */
    default Optional<Instant> getScheduleLoadedAt() {
        return Optional.empty();
    }

    /**
     * Retrieves when the realtime feed created the update the service answers with, see
     * {@link PublicTransitService#withRealtime()}.
     *
     * @return the instant the feed created the update, or empty if the service answers with the schedule alone
     */
    default Optional<Instant> getRealtimeUpdatedAt() {
        return Optional.empty();
    }

    /**
     * Checks if the schedule tells which of its trips are wheelchair accessible, see
     * {@link Trip#isWheelchairAccessible()}.
     *
     * @return true if the schedule has this information, false otherwise
     */
    boolean hasWheelchairAccessible();

    /**
     * Checks if the schedule tells which of its trips allow bikes, see {@link Trip#isBikeAllowed()}.
     *
     * @return true if the schedule has this information, false otherwise
     */
    boolean hasBikeAllowed();

    /**
     * Checks if the schedule tells the travel modes of its routes, see {@link Route#getTravelMode()}.
     *
     * @return true if the schedule has this information, false otherwise
     */
    boolean hasTravelModes();

    /**
     * Retrieves the travel modes of the routes of the schedule that have trips, in the order of the schedule: a query
     * chooses among them by their ids, see {@link org.naviqore.service.config.ConnectionQueryConfig}.
     *
     * @return the travel modes, each once
     */
    List<TravelMode> getTravelModes();

    /**
     * Searches for stops by name.
     *
     * @param like             the search term to match against stop names
     * @param searchType       the type of search to perform (STARTS_WITH, ENDS_WITH, CONTAINS, EXACT)
     * @param stopSortStrategy the sorting strategy for the results (RELEVANCE, ALPHABETICAL)
     * @return a list of stops matching the search criteria
     */
    List<Stop> getStops(String like, SearchType searchType, StopSortStrategy stopSortStrategy);

    /**
     * Retrieves the nearest stop to a given location.
     *
     * @param location the location to search around
     * @return the nearest stop to the specified location if any.
     */
    Optional<Stop> getNearestStop(GeoCoordinate location);

    /**
     * Retrieves the stops within a specified radius of a given location, nearest first. A child stop within the radius
     * is given as its parent stop, once.
     *
     * @param location the location to search around
     * @param radius   the radius to search within, in meters, greater than 0
     * @return the stops within the radius, ordered by their distance to the location
     */
    List<Stop> getNearestStops(GeoCoordinate location, int radius);

    /**
     * Retrieves the stop times (departures or arrivals) for a specific stop within a given time window, with the
     * realtime update of the schedule, see {@link RealtimeMode#REALTIME}.
     *
     * @param stop      the stop for which to retrieve stop times
     * @param from      the inclusive start datetime
     * @param to        the exclusive end datetime
     * @param timeType  whether to retrieve arrivals or departures
     * @param stopScope the scope for resolving stops (STRICT, CHILDREN, RELATED, NEARBY)
     * @return a list of stop times for the specified stop
     */
    List<StopTime> getStopTimes(Stop stop, OffsetDateTime from, OffsetDateTime to, TimeType timeType,
                                StopScope stopScope);

    /**
     * Retrieves the stop times (departures or arrivals) for a specific stop within a given time window. With the
     * realtime update of the schedule, the stop times are in the window, and in order, by their expected times where
     * their trips have them, else by their scheduled times; a canceled trip is listed at its scheduled times, a deleted
     * one not at all.
     *
     * @param stop         the stop for which to retrieve stop times
     * @param from         the inclusive start datetime
     * @param to           the exclusive end datetime
     * @param timeType     whether to retrieve arrivals or departures
     * @param stopScope    the scope for resolving stops (STRICT, CHILDREN, RELATED, NEARBY)
     * @param realtimeMode whether to list the stop times with the realtime update or as scheduled
     * @return a list of stop times for the specified stop; by default those of a service without realtime updates,
     * which lists its schedule in either mode
     */
    default List<StopTime> getStopTimes(Stop stop, OffsetDateTime from, OffsetDateTime to, TimeType timeType,
                                        StopScope stopScope, RealtimeMode realtimeMode) {
        return getStopTimes(stop, from, to, timeType, stopScope);
    }

    /**
     * Retrieves a random stop from the schedule.
     *
     * @return a random stop
     */
    default Stop getRandomStop() {
        return getRandomStop(new Random());
    }

    /**
     * Retrieves a random stop from the schedule using the provided random instance.
     *
     * @param random the random instance to use for selecting the stop
     * @return a random stop
     */
    Stop getRandomStop(Random random);

    /**
     * Retrieves a stop by its ID.
     *
     * @param stopId the ID of the stop to retrieve
     * @return the stop with the specified ID
     * @throws StopNotFoundException if no stop with the specified ID is found
     */
    Stop getStopById(String stopId) throws StopNotFoundException;

    /**
     * Retrieves a trip by its ID. A trip that the realtime update names on the date is retrieved with its update, also
     * if canceled, see {@link Trip#isCanceled()}, but not if deleted: then it is not active on the date.
     *
     * @param tripId the ID of the trip to retrieve
     * @param date   the date on which the trip should take place
     * @return the trip with the specified ID
     * @throws TripNotFoundException  if no trip with the specified ID is found
     * @throws TripNotActiveException if the trip is found but not active on specified date, or deleted on it
     */
    Trip getTripById(String tripId, LocalDate date) throws TripNotFoundException, TripNotActiveException;

    /**
     * Retrieves a route by its ID.
     *
     * @param routeId the ID of the route to retrieve
     * @return the route with the specified ID
     * @throws RouteNotFoundException if no route with the specified ID is found
     */
    Route getRouteById(String routeId) throws RouteNotFoundException;

}
