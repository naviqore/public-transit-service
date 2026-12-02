package org.naviqore.service;

import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.exception.ConnectionRoutingException;
import org.naviqore.utils.spatial.GeoCoordinate;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Routes connections and isolines between stops and locations, departing at or arriving by a time.
 * <ul>
 *     <li>Connections: without a time window, those no other connection beats in arrival (departure, for an arrival
 *     query) and number of transfers, each leaving as late as its arrival allows (arriving as early as its departure
 *     allows) unless the service is configured not to optimize travel times; with a time window, those leaving
 *     (arriving) in the window that no other connection beats in departure, arrival and number of transfers.</li>
 *     <li>Isolines: without a time window, the earliest arrival (latest departure) at each stop; with a time window,
 *     the shortest travel time to each stop among the connections leaving (arriving) in the window.</li>
 * </ul>
 * A maximum travel duration counts from leaving the origin to reaching the destination. Without a time window, a
 * connection query is searched on for two hours after its time (before it, for an arrival query) if a connection
 * takes too long: for every connection within the limit that leaves (arrives) in those two hours, it reports that
 * connection or one that beats it, so none only if none leaves in them. An isoline without a time window keeps the
 * earliest arrival at a stop (the latest departure from it) only if it is within the limit, also where a later
 * connection is. With a time window, the limit applies to the connections and isolines as defined above, and an
 * isoline tells whether a stop is reached within the limit by any connection leaving (arriving) in the window.
 * <p>
 * See {@code docs/routing.md} for the definitions and how they are routed.
 */
public interface ConnectionRoutingService {

    /**
     * Retrieves the supported routing features of the service.
     *
     * @return the supported routing features
     */
    RoutingFeatures getRoutingFeatures();

    /**
     * Retrieves possible connections between two locations at a specified time.
     *
     * @param source   the starting location
     * @param target   the destination location
     * @param time     the time of departure or arrival
     * @param timeType the type of time specified (departure or arrival)
     * @param config   additional configuration for the query
     * @return a list of possible connections between the source and target locations
     */
    List<Connection> getConnections(GeoCoordinate source, GeoCoordinate target, OffsetDateTime time, TimeType timeType,
                                    ConnectionQueryConfig config) throws ConnectionRoutingException;

    /**
     * Retrieves possible connections between two stops at a specified time.
     *
     * @param source   the starting stop
     * @param target   the destination stop
     * @param time     the time of departure or arrival
     * @param timeType the type of time specified (departure or arrival)
     * @param config   additional configuration for the query
     * @return a list of possible connections between the source and target stop
     */
    List<Connection> getConnections(Stop source, Stop target, OffsetDateTime time, TimeType timeType,
                                    ConnectionQueryConfig config) throws ConnectionRoutingException;

    /**
     * Retrieves possible connections between a coordinate and a stop target at a specified time.
     *
     * @param source   the starting coordinate
     * @param target   the destination stop
     * @param time     the time of departure or arrival
     * @param timeType the type of time specified (departure or arrival)
     * @param config   additional configuration for the query
     * @return a list of possible connections between the source and target stop
     */
    List<Connection> getConnections(GeoCoordinate source, Stop target, OffsetDateTime time, TimeType timeType,
                                    ConnectionQueryConfig config) throws ConnectionRoutingException;

    /**
     * Retrieves possible connections between a stop and a coordinate target at a specified time.
     *
     * @param source   the starting stop
     * @param target   the destination coordinate
     * @param time     the time of departure or arrival
     * @param timeType the type of time specified (departure or arrival)
     * @param config   additional configuration for the query
     * @return a list of possible connections between the source and target stop
     */
    List<Connection> getConnections(Stop source, GeoCoordinate target, OffsetDateTime time, TimeType timeType,
                                    ConnectionQueryConfig config) throws ConnectionRoutingException;

    /**
     * Retrieves a connection to each stop that is reachable from a location, or for an arrival query from each stop
     * that the location is reachable from: without a time window the earliest arrival (the latest departure), with one
     * the shortest travel time, as described for the isolines above.
     *
     * @param source   the location to start the journey from, or for an arrival query to end it at
     * @param time     the time of departure or arrival
     * @param timeType the type of time specified (departure or arrival)
     * @param config   additional configuration for the query
     * @return a map of the reachable stops to the connection to each (from each, for an arrival query)
     */
    Map<Stop, Connection> getIsolines(GeoCoordinate source, OffsetDateTime time, TimeType timeType,
                                      ConnectionQueryConfig config) throws ConnectionRoutingException;

    /**
     * Retrieves a connection to each stop that is reachable from a stop, or for an arrival query from each stop that
     * the stop is reachable from: without a time window the earliest arrival (the latest departure), with one the
     * shortest travel time, as described for the isolines above.
     *
     * @param source   the stop to start the journey from, or for an arrival query to end it at
     * @param time     the time of departure or arrival
     * @param timeType the type of time specified (departure or arrival)
     * @param config   additional configuration for the query
     * @return a map of the reachable stops to the connection to each (from each, for an arrival query)
     */
    Map<Stop, Connection> getIsolines(Stop source, OffsetDateTime time, TimeType timeType,
                                      ConnectionQueryConfig config) throws ConnectionRoutingException;
}
