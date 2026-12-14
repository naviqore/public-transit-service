package org.naviqore.service.raptor.routing;

import org.naviqore.raptor.RaptorAlgorithm;
import org.naviqore.service.Connection;
import org.naviqore.service.Stop;
import org.naviqore.service.TimeType;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.service.exception.ConnectionRoutingException;
import org.naviqore.service.raptor.convert.RealtimeTrips;
import org.naviqore.service.raptor.convert.TravelModeIndex;
import org.naviqore.service.walk.WalkCalculator;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.utils.spatial.GeoCoordinate;
import org.naviqore.utils.spatial.index.KDTree;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Facade to simplify the execution of different routing queries for connections (stop-to-stop, geo-to-geo, stop-to-geo
 * and geo-to-stop) and isolines (stop-source and geo-source). Hides the complexity of the preparation and execution of
 * the underlying RAPTOR routing calls and result construction for the service layer.
 */
public class RoutingQueryFacade {

    private final RoutingQueryUtils utils;

    public RoutingQueryFacade(ServiceConfig config, Timetable schedule,
                              KDTree<org.naviqore.timetable.model.Stop> spatialStopIndex, WalkCalculator walkCalculator,
                              RaptorAlgorithm raptor) {
        this(config, schedule, spatialStopIndex, walkCalculator, raptor, RealtimeTrips.NONE,
                new TravelModeIndex(schedule));
    }

    /**
     * @param realtimeTrips   the realtime trips the router runs beside the scheduled trips.
     * @param travelModeIndex the travel modes of the timetable, numbered as the router numbers them.
     */
    public RoutingQueryFacade(ServiceConfig config, Timetable schedule,
                              KDTree<org.naviqore.timetable.model.Stop> spatialStopIndex, WalkCalculator walkCalculator,
                              RaptorAlgorithm raptor, RealtimeTrips realtimeTrips, TravelModeIndex travelModeIndex) {
        this.utils = new RoutingQueryUtils(config, schedule, spatialStopIndex, walkCalculator, raptor, realtimeTrips,
                travelModeIndex);
    }

    public List<Connection> queryConnections(OffsetDateTime time, TimeType timeType, ConnectionQueryConfig queryConfig,
                                             Stop source, Stop target) throws ConnectionRoutingException {
        return new ConnectionStopToStop(time, timeType, queryConfig, utils, source, target).run();
    }

    public List<Connection> queryConnections(OffsetDateTime time, TimeType timeType, ConnectionQueryConfig queryConfig,
                                             Stop source, GeoCoordinate target) throws ConnectionRoutingException {
        return new ConnectionStopToGeo(time, timeType, queryConfig, utils, source, target).run();
    }

    public List<Connection> queryConnections(OffsetDateTime time, TimeType timeType, ConnectionQueryConfig queryConfig,
                                             GeoCoordinate source, Stop target) throws ConnectionRoutingException {
        return new ConnectionGeoToStop(time, timeType, queryConfig, utils, source, target).run();
    }

    public List<Connection> queryConnections(OffsetDateTime time, TimeType timeType, ConnectionQueryConfig queryConfig,
                                             GeoCoordinate source,
                                             GeoCoordinate target) throws ConnectionRoutingException {
        return new ConnectionGeoToGeo(time, timeType, queryConfig, utils, source, target).run();
    }

    public Map<Stop, Connection> queryIsolines(OffsetDateTime time, TimeType timeType,
                                               ConnectionQueryConfig queryConfig,
                                               Stop source) throws ConnectionRoutingException {
        return new IsolineStopSource(time, timeType, queryConfig, utils, source).run();
    }

    public Map<Stop, Connection> queryIsolines(OffsetDateTime time, TimeType timeType,
                                               ConnectionQueryConfig queryConfig,
                                               GeoCoordinate source) throws ConnectionRoutingException {
        return new IsolineGeoSource(time, timeType, queryConfig, utils, source).run();
    }
}
