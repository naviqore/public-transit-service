package org.naviqore.service.raptor.routing;

import org.jspecify.annotations.Nullable;
import org.naviqore.raptor.RaptorAlgorithm;
import org.naviqore.service.Connection;
import org.naviqore.service.Stop;
import org.naviqore.service.TimeType;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.utils.spatial.GeoCoordinate;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A connection query between two coordinates.
 * <p>
 * It also answers a query from or to a stop that the router does not know, since no trip calls there: the stops within
 * walking distance of the stop take its place, as for a location. The router does not tell which stop of a query it
 * does not know, so both ends are searched as locations, but a stop that it does know is still left and reached as a
 * stop: without a walk and without the access or egress time, see {@link #withoutWalkToItself}.
 */
class ConnectionGeoToGeo extends ConnectionQueryTemplate<GeoCoordinate, GeoCoordinate> {

    @Nullable
    private final Stop sourceStop;

    @Nullable
    private final Stop targetStop;

    /**
     * A connection between two locations. Needs a first mile and last mile walk.
     */
    ConnectionGeoToGeo(OffsetDateTime time, TimeType timeType, ConnectionQueryConfig queryConfig,
                       RoutingQueryUtils utils, GeoCoordinate source, GeoCoordinate target) {
        super(time, timeType, queryConfig, utils, source, target, false, false);
        sourceStop = null;
        targetStop = null;
    }

    /**
     * No departures on the source stop, try to walk to another stop.
     */
    ConnectionGeoToGeo(OffsetDateTime time, TimeType timeType, ConnectionQueryConfig queryConfig,
                       RoutingQueryUtils utils, Stop source, GeoCoordinate target) {
        super(time, timeType, queryConfig, utils, source.getCoordinate(), target, false, false);
        sourceStop = source;
        targetStop = null;
    }

    /**
     * No departures on the target stop, try to walk to another stop.
     */
    ConnectionGeoToGeo(OffsetDateTime time, TimeType timeType, ConnectionQueryConfig queryConfig,
                       RoutingQueryUtils utils, GeoCoordinate source, Stop target) {
        super(time, timeType, queryConfig, utils, source, target.getCoordinate(), false, false);
        sourceStop = null;
        targetStop = target;
    }

    /**
     * No departures on either the source or the target stop. Try to walk on both ends to another stop.
     */
    ConnectionGeoToGeo(OffsetDateTime time, TimeType timeType, ConnectionQueryConfig queryConfig,
                       RoutingQueryUtils utils, Stop source, Stop target) {
        super(time, timeType, queryConfig, utils, source.getCoordinate(), target.getCoordinate(), false, false);
        sourceStop = source;
        targetStop = target;
    }

    /**
     * Takes the walk and the access or egress time from a stop and its children among the stops within walking distance
     * of the stop, as a query from or to the stop does. No stop is added, a child out of walking distance neither: the
     * router rejects a query with a stop at both of its ends, so the ends stay the stops they are for a location.
     *
     * @param stops      the stops within walking distance of the stop, each with its time or its walk duration.
     * @param stopItself the stop and its children, each with the time or the walk duration of the stop itself.
     */
    private static <V> Map<String, V> withoutWalkToItself(Map<String, V> stops, Map<String, V> stopItself) {
        Map<String, V> result = new HashMap<>(stops);
        stopItself.forEach(result::replace);

        return result;
    }

    @Override
    protected Map<String, OffsetDateTime> prepareSourceStops(GeoCoordinate source) {
        Map<String, OffsetDateTime> stops = utils.getStopsWithWalkTimeFromLocation(source, time, timeType, queryConfig);
        return sourceStop == null ? stops : withoutWalkToItself(stops,
                utils.getAllChildStopsFromStop(sourceStop, time));
    }

    @Override
    protected Map<String, Integer> prepareTargetStops(GeoCoordinate target) {
        Map<String, Integer> stops = utils.getStopsWithWalkTimeFromLocation(target, queryConfig);
        return targetStop == null ? stops : withoutWalkToItself(stops, utils.getAllChildStopsFromStop(targetStop));
    }

    @Override
    protected List<Connection> handleInvalidStopException(RaptorAlgorithm.InvalidStopException exception,
                                                          GeoCoordinate source, GeoCoordinate target) {
        return List.of();
    }

    @Override
    protected Connection postprocessDepartureConnection(GeoCoordinate source, org.naviqore.raptor.Connection connection,
                                                        GeoCoordinate target) {
        // create first mile; this can either be a walk from the last stop in the RAPTOR connection to a coordinate or
        // in the special cases (see constructors), a walk from the last stop to another stop, which has no public
        // transit departures and therefore does not exist in the RAPTOR router.
        return getConnection(target, connection, source, sourceStop, targetStop);
    }

    @Override
    protected Connection postprocessArrivalConnection(GeoCoordinate source, org.naviqore.raptor.Connection connection,
                                                      GeoCoordinate target) {
        // switch the departure case, since we are going back in time in arrival
        return getConnection(source, connection, target, targetStop, sourceStop);
    }

    private Connection getConnection(GeoCoordinate end, org.naviqore.raptor.Connection connection, GeoCoordinate start,
                                     @Nullable Stop startStop, @Nullable Stop endStop) {
        OffsetDateTime departureTime = connection.getDepartureTime();
        RoutingQueryUtils.Mile firstMile = startStop == null ? utils.createFirstWalk(start, connection.getFromStopId(),
                departureTime) : utils.createFirstWalkTransfer(startStop, connection.getFromStopId(), departureTime);

        OffsetDateTime arrivalTime = connection.getArrivalTime();
        RoutingQueryUtils.Mile lastMile = endStop == null ? utils.createLastWalk(end, connection.getToStopId(),
                arrivalTime) : utils.createLastWalkTransfer(endStop, connection.getToStopId(), arrivalTime);

        return utils.composeConnection(firstMile, connection, lastMile);
    }

    @Override
    protected ConnectionQueryTemplate<GeoCoordinate, GeoCoordinate> swap(GeoCoordinate source, GeoCoordinate target) {
        return new ConnectionGeoToGeo(time, timeType, queryConfig, utils, target, source);
    }
}
