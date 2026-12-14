package org.naviqore.service.raptor;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.naviqore.raptor.router.RaptorRouter;
import org.naviqore.raptor.router.RealtimeLayer;
import org.naviqore.service.*;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.service.exception.*;
import org.naviqore.service.raptor.convert.RealtimeTrips;
import org.naviqore.service.raptor.convert.TravelModeIndex;
import org.naviqore.service.raptor.routing.RoutingQueryFacade;
import org.naviqore.service.repo.RealtimeRepository;
import org.naviqore.service.walk.WalkCalculator;
import org.naviqore.timetable.RoutePartitioner;
import org.naviqore.timetable.model.StopTimeOnServiceDay;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.realtime.RealtimeUpdate;
import org.naviqore.timetable.realtime.StopTimeUpdate;
import org.naviqore.timetable.realtime.TripUpdate;
import org.naviqore.timetable.type.AccessibilityInformation;
import org.naviqore.timetable.type.BikeInformation;
import org.naviqore.utils.search.SearchIndex;
import org.naviqore.utils.spatial.GeoCoordinate;
import org.naviqore.utils.spatial.index.KDTree;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * The public transit service on a timetable, routed by RAPTOR. It answers with the schedule alone or with a realtime
 * update of it, see {@link #withRealtime()}; a service with an update is a service of its own, so that it is replaced
 * as a whole while queries run on the one before. All services of a timetable share its router: an update is a realtime
 * layer over it (see {@link RealtimeLayer}), which the service builds anew unless its update changes the trips as the
 * one before.
 */
@Slf4j
public class RaptorService implements PublicTransitService {

    private final ServiceConfig config;
    private final Timetable schedule;
    private final Instant scheduleLoadedAt;
    @Getter
    private final Validity validity;
    // the travel modes of the routes with trips, numbered as the router numbers them
    private final TravelModeIndex travelModeIndex;
    @Getter
    private final List<TravelMode> travelModes;
    private final KDTree<org.naviqore.timetable.model.Stop> spatialStopIndex;
    private final SearchIndex<org.naviqore.timetable.model.Stop> stopSearchIndex;
    private final List<? extends org.naviqore.timetable.model.Stop> stops;
    private final WalkCalculator walkCalculator;

    private final StopScopeResolver resolver;
    @Getter(AccessLevel.PACKAGE)
    private final RaptorRouter raptorRouter;
    private final RoutingQueryFacade routing;

    private final RealtimeTrips realtimeTrips;
    // the realtime update as a layer over the router
    @Getter(AccessLevel.PACKAGE)
    private final RealtimeLayer realtimeLayer;
    // the sub-routes of the timetable, the routes of the router that the realtime layer names
    private final RoutePartitioner partitioner;

    RaptorService(ServiceConfig serviceConfig, Timetable schedule, Instant scheduleLoadedAt,
                  KDTree<org.naviqore.timetable.model.Stop> spatialStopIndex,
                  SearchIndex<org.naviqore.timetable.model.Stop> stopSearchIndex, WalkCalculator walkCalculator,
                  RaptorRouter raptorRouter, RoutePartitioner partitioner, TravelModeIndex travelModeIndex) {
        this.config = serviceConfig;
        this.schedule = schedule;
        this.scheduleLoadedAt = scheduleLoadedAt;
        this.spatialStopIndex = spatialStopIndex;
        this.stopSearchIndex = stopSearchIndex;
        this.walkCalculator = walkCalculator;
        this.realtimeTrips = RealtimeTrips.NONE;
        this.realtimeLayer = RealtimeLayer.NONE;
        this.partitioner = partitioner;
        // the schedule is immutable after initialization, so the candidates for random selection can be derived once;
        // they are sorted by id since the iteration order of the immutable schedule map varies between JVM runs, which
        // would otherwise make the selection non-reproducible even for a seeded random instance
        this.stops = schedule.getStops()
                .values()
                .stream()
                .sorted(Comparator.comparing(org.naviqore.timetable.model.Stop::getId))
                .toList();

        this.validity = new RaptorServiceValidity(schedule);
        this.travelModeIndex = travelModeIndex;
        this.travelModes = travelModeIndex.getTravelModes().stream().map(TypeMapper::map).toList();
        this.resolver = new StopScopeResolver(schedule, spatialStopIndex, serviceConfig.getWalkSearchRadius());
        this.raptorRouter = raptorRouter;
        this.routing = new RoutingQueryFacade(serviceConfig, schedule, spatialStopIndex, walkCalculator, raptorRouter,
                realtimeTrips, travelModeIndex);
    }

    // the service with another realtime update, which shares the rest of the service it is built from
    private RaptorService(RaptorService service, RealtimeTrips realtimeTrips, RealtimeLayer realtimeLayer) {
        this.config = service.config;
        this.schedule = service.schedule;
        this.scheduleLoadedAt = service.scheduleLoadedAt;
        this.validity = service.validity;
        this.travelModeIndex = service.travelModeIndex;
        this.travelModes = service.travelModes;
        this.spatialStopIndex = service.spatialStopIndex;
        this.stopSearchIndex = service.stopSearchIndex;
        this.stops = service.stops;
        this.walkCalculator = service.walkCalculator;
        this.resolver = service.resolver;
        this.raptorRouter = service.raptorRouter;
        this.realtimeTrips = realtimeTrips;
        this.realtimeLayer = realtimeLayer;
        this.partitioner = service.partitioner;
        this.routing = new RoutingQueryFacade(config, schedule, spatialStopIndex, walkCalculator,
                raptorRouter.withRealtime(realtimeLayer), realtimeTrips, travelModeIndex);
    }

    /**
     * Gets the time of a stop time that its window and order go by: expected, if its trip has a realtime update that
     * expects it, else scheduled.
     */
    private static OffsetDateTime getTime(StopTime stopTime, TimeType timeType) {
        return switch (timeType) {
            case DEPARTURE -> stopTime.getExpectedDepartureTime().orElse(stopTime.getDepartureTime());
            case ARRIVAL -> stopTime.getExpectedArrivalTime().orElse(stopTime.getArrivalTime());
        };
    }

    private static boolean isWithin(OffsetDateTime time, OffsetDateTime from, OffsetDateTime until) {
        return !time.isBefore(from) && time.isBefore(until);
    }

    private static StopTime map(StopTimeOnServiceDay<?> stopTime, RealtimeTrips realtimeTrips) {
        TripUpdate update = realtimeTrips.getTripUpdate(stopTime.stopTime().trip().getId(), stopTime.serviceDay())
                .orElse(null);
        return TypeMapper.map(stopTime.stopTime(), stopTime.serviceDay(), update);
    }

    /**
     * Builds the service with the current realtime update of the timetable, which its realtime repository reads.
     */
    @Override
    public RaptorService withRealtime() throws IOException, InterruptedException {
        RealtimeRepository realtimeRepository = config.getRealtimeRepository();
        if (realtimeRepository == null) {
            throw new IllegalStateException("The service is configured without a realtime repository.");
        }

        RealtimeUpdate update = realtimeRepository.get(schedule);
        Optional<Instant> timestamp = realtimeTrips.getTimestamp();
        if (timestamp.isPresent() && !update.getTimestamp().isAfter(timestamp.get())) {
            log.info("Kept the realtime update of {}, the one read is not newer", timestamp.get());
            return this;
        }

        long start = System.nanoTime();
        RealtimeTrips updatedTrips = new RealtimeTrips(schedule, update);
        if (updatedTrips.hasSameChanges(realtimeTrips)) {
            log.info("Kept the realtime layer with the realtime update of {}, which changes the trips as before",
                    update.getTimestamp());
            return new RaptorService(this, updatedTrips, realtimeLayer);
        }

        RealtimeLayer updatedLayer = buildRealtimeLayer(updatedTrips);
        // a query scans the service days around its date, see RaptorConfig#getDaysToScan()
        Set<LocalDate> serviceDays = new TreeSet<>();
        for (LocalDate serviceDay : updatedLayer.getServiceDays()) {
            serviceDays.add(serviceDay.minusDays(1));
            serviceDays.add(serviceDay);
            serviceDays.add(serviceDay.plusDays(1));
        }
        serviceDays.forEach(serviceDay -> raptorRouter.prepareStopTimesForDate(serviceDay, updatedLayer));
        log.info("Built the realtime layer with the realtime update of {}, of {} trips, in {} ms",
                update.getTimestamp(), update.getTripUpdates().size(), (System.nanoTime() - start) / 1_000_000);

        return new RaptorService(this, updatedTrips, updatedLayer);
    }

    /**
     * Builds the realtime layer of realtime trips over the router: a canceled trip is switched off on its service day,
     * a changed one runs that day as its realtime trip, at the stops of its sub-route, and without boarding or
     * alighting at a stop it skips.
     */
    private RealtimeLayer buildRealtimeLayer(RealtimeTrips trips) {
        RealtimeLayer.Builder builder = raptorRouter.realtimeLayerBuilder();
        for (String tripId : trips.getChangedTripIds()) {
            for (LocalDate serviceDay : trips.getChangedServiceDays(tripId)) {
                TripUpdate tripUpdate = trips.getTripUpdate(tripId, serviceDay).orElseThrow();
                if (tripUpdate.canceled()) {
                    org.naviqore.timetable.model.Trip trip = Objects.requireNonNull(schedule.getTrips().get(tripId));
                    String routeId = Objects.requireNonNull(partitioner.getSubRoute(trip)).getId();
                    builder.switchOff(routeId, tripId, serviceDay);
                }
            }
        }

        for (RealtimeTrips.RealtimeTrip realtimeTrip : trips.getRealtimeTrips()) {
            org.naviqore.timetable.model.Trip trip = realtimeTrip.trip();
            String routeId = Objects.requireNonNull(partitioner.getSubRoute(trip)).getId();
            boolean wheelchairAccessible = trip.getWheelchairAccessible() == AccessibilityInformation.ACCESSIBLE;
            boolean bikeAllowed = trip.getBikesAllowed() == BikeInformation.ALLOWED;
            int travelMode = travelModeIndex.indexOf(trip.getRoute().getTravelMode());
            builder.addTrip(realtimeTrip.id(), routeId, trip.getId(), realtimeTrip.serviceDay(), travelMode,
                    wheelchairAccessible, bikeAllowed);
            List<? extends org.naviqore.timetable.model.StopTime> stopTimes = trip.getStopTimes();
            List<StopTimeUpdate> stopTimeUpdates = realtimeTrip.update().stopTimeUpdates();
            for (int i = 0; i < stopTimes.size(); i++) {
                org.naviqore.timetable.model.StopTime stopTime = stopTimes.get(i);
                StopTimeUpdate stopTimeUpdate = stopTimeUpdates.get(i);
                boolean served = !stopTimeUpdate.skipped();
                builder.addStopTime(realtimeTrip.id(), stopTime.stop().getId(),
                        stopTimeUpdate.arrival().getTotalSeconds(), stopTimeUpdate.departure().getTotalSeconds(),
                        served && stopTime.pickupType().isPossible(), served && stopTime.dropOffType().isPossible());
            }
        }

        return builder.build();
    }

    @Override
    public Optional<String> getScheduleVersion() {
        return schedule.getVersion();
    }

    @Override
    public Optional<Instant> getScheduleLoadedAt() {
        return Optional.of(scheduleLoadedAt);
    }

    @Override
    public Optional<Instant> getRealtimeUpdatedAt() {
        return realtimeTrips.getTimestamp();
    }

    @Override
    public boolean hasWheelchairAccessible() {
        return schedule.hasTripAccessibilityInformation();
    }

    @Override
    public boolean hasBikeAllowed() {
        return schedule.hasTripBikeInformation();
    }

    @Override
    public boolean hasTravelModes() {
        // timetable routes always have a travel mode, so this is always true
        return true;
    }

    @Override
    public List<Stop> getStops(String like, SearchType searchType, StopSortStrategy stopSortStrategy) {
        log.info("Searching for stops matching '{}', with search type '{}' and sort strategy '{}'", like, searchType,
                stopSortStrategy);

        return stopSearchIndex.search(like.toLowerCase(Locale.ROOT), TypeMapper.map(searchType))
                .stream()
                .sorted(stopSortStrategy.getComparator(like))
                .map(TypeMapper::map)
                .toList();
    }

    @Override
    public Optional<Stop> getNearestStop(GeoCoordinate location) {
        log.info("Searching for nearest stop to location '({}, {})'", location.getFirstComponent(),
                location.getSecondComponent());

        org.naviqore.timetable.model.Stop stop = spatialStopIndex.nearestNeighbor(location);

        // if nearest stop, which could be null, is a child stop, return parent stop
        if (stop != null && stop.getParent().isPresent() && !stop.getParent().get().equals(stop)) {
            stop = stop.getParent().get();
        }

        return Optional.ofNullable(stop).map(TypeMapper::map);
    }

    @Override
    public List<Stop> getNearestStops(GeoCoordinate location, int radius) {
        log.info("Searching for nearest stops to location '({}, {})', within radius '{} m'",
                location.getFirstComponent(), location.getSecondComponent(), radius);

        // a set holds each parent stop once
        Set<org.naviqore.timetable.model.Stop> stops = new LinkedHashSet<>();
        for (org.naviqore.timetable.model.Stop stop : spatialStopIndex.rangeSearch(location, radius)) {
            // if nearest stop is a child stop, return parent stop
            if (stop.getParent().isPresent() && !stop.getParent().get().equals(stop)) {
                stop = stop.getParent().get();
            }
            stops.add(stop);
        }

        return stops.stream()
                .sorted(Comparator.<org.naviqore.timetable.model.Stop>comparingDouble(
                                stop -> stop.getCoordinate().distanceTo(location))
                        .thenComparing(org.naviqore.timetable.model.Stop::getId))
                .map(TypeMapper::map)
                .toList();
    }

    @Override
    public List<StopTime> getStopTimes(Stop stop, OffsetDateTime from, OffsetDateTime until, TimeType timeType,
                                       StopScope scope) {
        return getStopTimes(stop, from, until, timeType, scope, RealtimeMode.REALTIME);
    }

    @Override
    public List<StopTime> getStopTimes(Stop stop, OffsetDateTime from, OffsetDateTime until, TimeType timeType,
                                       StopScope scope, RealtimeMode realtimeMode) {
        log.info("Querying {} for stop '{}' with scope '{}', from '{}', until '{}', realtime mode '{}'",
                timeType == TimeType.DEPARTURE ? "departures" : "arrivals", stop.getId(), scope, from, until,
                realtimeMode);

        // a stop time is in the window at its expected time, which is up to the most delay of the realtime update
        // later than scheduled and up to its most earliness earlier
        RealtimeTrips trips = realtimeMode == RealtimeMode.REALTIME ? realtimeTrips : RealtimeTrips.NONE;
        OffsetDateTime scheduledFrom = from.minusSeconds(trips.getMaximumDelay());
        OffsetDateTime scheduledUntil = until.plusSeconds(trips.getMaximumEarliness());
        org.naviqore.timetable.type.TimeType scheduleTimeType = TypeMapper.mapToTimetable(timeType);

        return resolver.resolve(stop, scope)
                .stream()
                .flatMap(id -> schedule.getStopTimes(id, scheduledFrom, scheduledUntil, scheduleTimeType).stream())
                .filter(stopTime -> !trips.isDeleted(stopTime.stopTime().trip().getId(), stopTime.serviceDay()))
                .map(stopTime -> map(stopTime, trips))
                .filter(stopTime -> isWithin(getTime(stopTime, timeType), from, until))
                .sorted(Comparator.comparing(stopTime -> getTime(stopTime, timeType)))
                .toList();
    }

    @Override
    public Stop getRandomStop(Random random) {
        return TypeMapper.map(stops.get(random.nextInt(stops.size())));
    }

    @Override
    public Stop getStopById(String stopId) throws StopNotFoundException {
        org.naviqore.timetable.model.Stop stop = schedule.getStops().get(stopId);

        if (stop == null) {
            throw new StopNotFoundException(stopId);
        }

        return TypeMapper.map(stop);
    }

    @Override
    public Trip getTripById(String tripId, LocalDate date) throws TripNotFoundException, TripNotActiveException {
        org.naviqore.timetable.model.Trip trip = schedule.getTrips().get(tripId);

        if (trip == null) {
            throw new TripNotFoundException(tripId);
        }

        // a trip the realtime update cancels is given as canceled, not as inactive, unless it deletes it
        Optional<TripUpdate> update = realtimeTrips.getTripUpdate(tripId, date);
        if (update.isPresent() && update.get().deleted()) {
            throw new TripNotActiveException(tripId, date);
        }
        if (update.isPresent()) {
            return TypeMapper.map(trip, date, update.get());
        }

        if (!trip.getCalendar().isServiceAvailable(date)) {
            throw new TripNotActiveException(tripId, date);
        }

        return TypeMapper.map(trip, date);
    }

    @Override
    public Route getRouteById(String routeId) throws RouteNotFoundException {
        org.naviqore.timetable.model.Route route = schedule.getRoutes().get(routeId);

        if (route == null) {
            throw new RouteNotFoundException(routeId);
        }

        return TypeMapper.map(route);
    }

    @Override
    public RoutingFeatures getRoutingFeatures() {
        return new RoutingFeatures(true, true, true, true, schedule.hasTripAccessibilityInformation(),
                schedule.hasTripBikeInformation(), true);
    }

    @Override
    public List<Connection> getConnections(Stop source, Stop target, OffsetDateTime time, TimeType timeType,
                                           ConnectionQueryConfig config) throws ConnectionRoutingException {
        log.info("Routing connections from stop '{}' to stop '{}', time '{}', time type '{}'", source.getId(),
                target.getId(), time, timeType);

        return routing.queryConnections(time, timeType, config, source, target);
    }

    @Override
    public List<Connection> getConnections(GeoCoordinate source, GeoCoordinate target, OffsetDateTime time,
                                           TimeType timeType,
                                           ConnectionQueryConfig config) throws ConnectionRoutingException {
        log.info("Routing connections from location '({}, {})' to location '({}, {})', time '{}', time type '{}'",
                source.getFirstComponent(), source.getSecondComponent(), target.getFirstComponent(),
                target.getSecondComponent(), time, timeType);

        return routing.queryConnections(time, timeType, config, source, target);
    }

    @Override
    public List<Connection> getConnections(Stop source, GeoCoordinate target, OffsetDateTime time, TimeType timeType,
                                           ConnectionQueryConfig config) throws ConnectionRoutingException {
        log.info("Routing connections from stop '{}' to location '({}, {})', time '{}', time type '{}'", source.getId(),
                target.getFirstComponent(), target.getSecondComponent(), time, timeType);

        return routing.queryConnections(time, timeType, config, source, target);
    }

    @Override
    public List<Connection> getConnections(GeoCoordinate source, Stop target, OffsetDateTime time, TimeType timeType,
                                           ConnectionQueryConfig config) throws ConnectionRoutingException {
        log.info("Routing connections from location '({}, {})' to stop '{}', time '{}', time type '{}'",
                source.getFirstComponent(), source.getSecondComponent(), target.getId(), time, timeType);

        return routing.queryConnections(time, timeType, config, source, target);
    }

    @Override
    public Map<Stop, Connection> getIsolines(GeoCoordinate source, OffsetDateTime time, TimeType timeType,
                                             ConnectionQueryConfig config) throws ConnectionRoutingException {
        log.info("Routing isolines from location '({}, {})', time '{}', time type '{}'", source.getFirstComponent(),
                source.getSecondComponent(), time, timeType);

        return routing.queryIsolines(time, timeType, config, source);
    }

    @Override
    public Map<Stop, Connection> getIsolines(Stop source, OffsetDateTime time, TimeType timeType,
                                             ConnectionQueryConfig config) throws ConnectionRoutingException {
        log.info("Routing isolines from stop '{}', time '{}', time type '{}'", source.getId(), time, timeType);

        return routing.queryIsolines(time, timeType, config, source);
    }

}
