package org.naviqore.app.service;

import lombok.extern.slf4j.Slf4j;
import org.naviqore.app.config.NaviqoreProperties;
import org.naviqore.service.*;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.service.exception.*;
import org.naviqore.utils.spatial.GeoCoordinate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

@Service
@Slf4j
public class PublicTransitSpringService implements PublicTransitService, SchedulingConfigurer {

    private final ServiceConfig config;
    private final String updateCron;
    private final String realtimeUpdateCron;
    // volatile, so that the queries see the delegate the scheduler sets as soon as it is set
    private volatile PublicTransitService delegate;

    @Autowired
    public PublicTransitSpringService(ServiceConfigParser parser, NaviqoreProperties properties) {
        log.info("Initializing public transit spring service");
        this.config = parser.getServiceConfig();
        this.updateCron = properties.getGtfs().getStaticFeed().getUpdateCron();
        this.realtimeUpdateCron = properties.getGtfs().getRealtime().getUpdateCron();
        this.delegate = createDelegate();
    }

    /**
     * Schedules the updates of the static GTFS feed, and of the realtime feed if there is one, by the cron expressions
     * of the bound properties, which also hold their defaults. The scheduler has a thread for each (see
     * spring.task.scheduling.pool.size, which the application sets by default), so that an update of the static feed
     * does not hold up the realtime updates.
     */
    @Override
    public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
        taskRegistrar.addCronTask(this::updateStaticScheduleTask, updateCron);
        if (config.getRealtimeRepository() != null) {
            taskRegistrar.addCronTask(this::updateRealtimeTask, realtimeUpdateCron);
        }
    }

    /**
     * Updates the service with the static feed. The new service is built outside the lock, as that takes long, such as
     * to download the feed, so that the realtime updates of the service before go on meanwhile; only its realtime
     * update and the replacement run one at a time with the realtime updates, so that no update replaces the service
     * another one builds on.
     */
    public void updateStaticScheduleTask() {
        log.info("Updating public transit service with static GTFS");
        try {
            PublicTransitService service = createService();
            // the queries go on with the service before until it is replaced
            synchronized (this) {
                delegate = applyRealtime(service);
            }
            log.info("Successfully updated public transit service with static GTFS");
        } catch (Exception e) {
            log.error("Failed to update public transit service", e);
        }
    }

    /**
     * Updates the service with the current realtime update of its schedule, which replaces the update before. If the
     * feed cannot be read, the service keeps answering with the update before, until the next update succeeds.
     */
    public synchronized void updateRealtimeTask() {
        log.info("Updating public transit service with GTFS Realtime");
        try {
            delegate = delegate.withRealtime();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("Interrupted while updating public transit service with GTFS Realtime", e);
        } catch (Exception e) {
            log.error("Failed to update public transit service with GTFS Realtime", e);
        }
    }

    /**
     * Creates the service with the current realtime update, if there is a realtime feed, so that it answers with the
     * update from the start, and after an update of the static feed with no gap until the next realtime update. The
     * feed answers with the newest feed it has read while it is older or cannot be read, so an update of the static
     * feed keeps the realtime update. If there is no such feed, or it does not fit the new schedule, the service
     * answers as scheduled until the next realtime update succeeds.
     */
    private PublicTransitService createDelegate() {
        return applyRealtime(createService());
    }

    private PublicTransitService createService() {
        try {
            return new PublicTransitServiceFactory(config).create();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to create public transit service", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while creating public transit service", e);
        }
    }

    private PublicTransitService applyRealtime(PublicTransitService service) {
        if (config.getRealtimeRepository() == null) {
            return service;
        }
        try {
            return service.withRealtime();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while creating public transit service", e);
        } catch (Exception e) {
            log.error("Failed to update the new public transit service with GTFS Realtime", e);
            return service;
        }
    }

    @Override
    public PublicTransitService withRealtime() throws IOException, InterruptedException {
        return delegate.withRealtime();
    }

    @Override
    public Validity getValidity() {
        return delegate.getValidity();
    }

    @Override
    public Optional<String> getScheduleVersion() {
        return delegate.getScheduleVersion();
    }

    @Override
    public Optional<Instant> getScheduleLoadedAt() {
        return delegate.getScheduleLoadedAt();
    }

    @Override
    public Optional<Instant> getRealtimeUpdatedAt() {
        return delegate.getRealtimeUpdatedAt();
    }

    @Override
    public boolean hasWheelchairAccessible() {
        return delegate.hasWheelchairAccessible();
    }

    @Override
    public boolean hasBikeAllowed() {
        return delegate.hasBikeAllowed();
    }

    @Override
    public boolean hasTravelModes() {
        return delegate.hasTravelModes();
    }

    @Override
    public List<TravelMode> getTravelModes() {
        return delegate.getTravelModes();
    }

    @Override
    public List<Stop> getStops(String like, SearchType searchType, StopSortStrategy stopSortStrategy) {
        return delegate.getStops(like, searchType, stopSortStrategy);
    }

    @Override
    public Optional<Stop> getNearestStop(GeoCoordinate location) {
        return delegate.getNearestStop(location);
    }

    @Override
    public List<Stop> getNearestStops(GeoCoordinate location, int radius) {
        return delegate.getNearestStops(location, radius);
    }

    @Override
    public List<StopTime> getStopTimes(Stop stop, OffsetDateTime from, OffsetDateTime to, TimeType timeType,
                                       StopScope stopScope) {
        return delegate.getStopTimes(stop, from, to, timeType, stopScope);
    }

    @Override
    public List<StopTime> getStopTimes(Stop stop, OffsetDateTime from, OffsetDateTime to, TimeType timeType,
                                       StopScope stopScope, RealtimeMode realtimeMode) {
        return delegate.getStopTimes(stop, from, to, timeType, stopScope, realtimeMode);
    }

    @Override
    public RoutingFeatures getRoutingFeatures() {
        return delegate.getRoutingFeatures();
    }

    @Override
    public List<Connection> getConnections(GeoCoordinate source, GeoCoordinate target, OffsetDateTime time,
                                           TimeType timeType,
                                           ConnectionQueryConfig config) throws ConnectionRoutingException {
        return delegate.getConnections(source, target, time, timeType, config);
    }

    @Override
    public List<Connection> getConnections(Stop source, Stop target, OffsetDateTime time, TimeType timeType,
                                           ConnectionQueryConfig config) throws ConnectionRoutingException {
        return delegate.getConnections(source, target, time, timeType, config);
    }

    @Override
    public List<Connection> getConnections(Stop source, GeoCoordinate target, OffsetDateTime time, TimeType timeType,
                                           ConnectionQueryConfig config) throws ConnectionRoutingException {
        return delegate.getConnections(source, target, time, timeType, config);
    }

    @Override
    public List<Connection> getConnections(GeoCoordinate source, Stop target, OffsetDateTime time, TimeType timeType,
                                           ConnectionQueryConfig config) throws ConnectionRoutingException {
        return delegate.getConnections(source, target, time, timeType, config);
    }

    @Override
    public Map<Stop, Connection> getIsolines(GeoCoordinate source, OffsetDateTime time, TimeType timeType,
                                             ConnectionQueryConfig config) throws ConnectionRoutingException {
        return delegate.getIsolines(source, time, timeType, config);
    }

    @Override
    public Map<Stop, Connection> getIsolines(Stop source, OffsetDateTime time, TimeType timeType,
                                             ConnectionQueryConfig config) throws ConnectionRoutingException {
        return delegate.getIsolines(source, time, timeType, config);
    }

    @Override
    public Stop getRandomStop(Random random) {
        return delegate.getRandomStop(random);
    }

    @Override
    public Stop getStopById(String stopId) throws StopNotFoundException {
        return delegate.getStopById(stopId);
    }

    @Override
    public Trip getTripById(String tripId, LocalDate date) throws TripNotFoundException, TripNotActiveException {
        return delegate.getTripById(tripId, date);
    }

    @Override
    public Route getRouteById(String routeId) throws RouteNotFoundException {
        return delegate.getRouteById(routeId);
    }

}