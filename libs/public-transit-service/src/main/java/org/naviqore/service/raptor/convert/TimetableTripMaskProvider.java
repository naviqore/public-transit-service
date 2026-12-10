package org.naviqore.service.raptor.convert;

import org.jspecify.annotations.Nullable;
import org.naviqore.raptor.QueryConfig;
import org.naviqore.raptor.router.RaptorTripMaskProvider;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.timetable.model.Calendar;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.model.Trip;
import org.naviqore.timetable.type.AccessibilityInformation;
import org.naviqore.timetable.type.BikeInformation;
import org.naviqore.timetable.type.TravelMode;
import org.naviqore.utils.cache.EvictionCache;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Provides the trip masks of a timetable to RAPTOR.
 * <p>
 * When RAPTOR sets its trips, each trip is resolved once to its calendar, travel mode, wheelchair accessibility and
 * bike information. A day's mask then asks each calendar once whether it runs on that day, and each trip reads the
 * answer of its calendar.
 * <p>
 * With realtime trips (see {@link RealtimeTrips}), a realtime trip runs on its service day alone, and a trip of the
 * timetable not on the days its update changes it on. A date with changes has a service id of its own. A query that
 * routes as scheduled (see {@code realtime} of {@link QueryConfig}) runs no realtime trip and each trip of the
 * timetable by its calendar, so that its service id is that of the date without changes.
 */
public class TimetableTripMaskProvider implements RaptorTripMaskProvider {

    private static final byte WHEELCHAIR_ACCESSIBLE = 1;
    private static final byte BIKE_ALLOWED = 2;

    private final Timetable schedule;
    private final RealtimeTrips realtimeTrips;
    private final TimetableTripMaskProvider.MaskCache cache;
    private Calendar[] calendars = new Calendar[0];
    // the calendars as scheduled, without the realtime update, at the same indices
    private Calendar[] scheduledCalendars = new Calendar[0];
    private RouteTrips @Nullable [] routes = null;

    public TimetableTripMaskProvider(Timetable schedule) {
        this(schedule, ServiceConfig.DEFAULT_RAPTOR_STOP_TIME_CACHE_SIZE,
                EvictionCache.Strategy.valueOf(ServiceConfig.DEFAULT_RAPTOR_STOP_TIME_CACHE_STRATEGY.name()));
    }

    /**
     * @param schedule  the timetable.
     * @param cacheSize the number of service days whose stop times the router caches: the active services of twenty
     *                  times as many dates are cached, at most 365.
     * @param strategy  the eviction strategy of the cache.
     */
    public TimetableTripMaskProvider(Timetable schedule, int cacheSize, EvictionCache.Strategy strategy) {
        this(schedule, RealtimeTrips.NONE, cacheSize, strategy);
    }

    /**
     * @param schedule      the timetable.
     * @param realtimeTrips the realtime trips RAPTOR runs beside the trips of the timetable.
     * @param cacheSize     the number of service days whose stop times the router caches: the active services of twenty
     *                      times as many dates are cached, at most 365.
     * @param strategy      the eviction strategy of the cache.
     */
    public TimetableTripMaskProvider(Timetable schedule, RealtimeTrips realtimeTrips, int cacheSize,
                                     EvictionCache.Strategy strategy) {
        this.schedule = schedule;
        this.realtimeTrips = realtimeTrips;
        this.cache = new TimetableTripMaskProvider.MaskCache(cacheSize, strategy);
    }

    private static EnumSet<TravelMode> mapToTravelModes(EnumSet<org.naviqore.raptor.TravelMode> travelModes) {
        if (travelModes.isEmpty()) {
            return EnumSet.allOf(TravelMode.class);
        }
        EnumSet<TravelMode> timetableTravelModes = EnumSet.noneOf(TravelMode.class);
        for (org.naviqore.raptor.TravelMode travelMode : travelModes) {
            timetableTravelModes.add(TravelMode.valueOf(travelMode.name()));
        }
        return timetableTravelModes;
    }

    /**
     * Gets the calendar a trip of RAPTOR runs by as scheduled: a realtime trip never runs, a trip of the timetable by
     * its calendar.
     */
    private static Calendar asScheduled(Calendar calendar) {
        return switch (calendar) {
            case ServiceDayCalendar _ -> NoServiceCalendar.INSTANCE;
            case CalendarExceptChanged changed -> changed.calendar();
            default -> calendar;
        };
    }

    private static byte flagsOf(Trip trip) {
        byte flags = 0;
        if (trip.getWheelchairAccessible() == AccessibilityInformation.ACCESSIBLE) {
            flags |= WHEELCHAIR_ACCESSIBLE;
        }
        if (trip.getBikesAllowed() == BikeInformation.ALLOWED) {
            flags |= BIKE_ALLOWED;
        }
        return flags;
    }

    public void clearCache() {
        cache.clear();
    }

    @Override
    public void setTripIds(Map<String, String[]> routeTripIds) {
        boolean hasTripFlags = schedule.hasTripAccessibilityInformation() || schedule.hasTripBikeInformation();
        Map<String, Integer> calendarIndices = new HashMap<>();
        List<Calendar> calendars = new ArrayList<>();
        List<RouteTrips> routes = new ArrayList<>(routeTripIds.size());

        for (Map.Entry<String, String[]> entry : routeTripIds.entrySet()) {
            String[] tripIds = entry.getValue();
            TravelMode travelMode = null;
            int[] tripCalendars = new int[tripIds.length];
            byte[] tripFlags = hasTripFlags ? new byte[tripIds.length] : null;

            for (int i = 0; i < tripIds.length; i++) {
                RealtimeTrips.RealtimeTrip realtimeTrip = realtimeTrips.getRealtimeTrip(tripIds[i]);
                Trip trip = realtimeTrip == null ? Objects.requireNonNull(
                        schedule.getTrips().get(tripIds[i])) : realtimeTrip.trip();
                if (i == 0) {
                    travelMode = trip.getRoute().getTravelMode();
                }

                Calendar calendar = getCalendar(trip, realtimeTrip);
                Integer calendarIndex = calendarIndices.get(calendar.getId());
                if (calendarIndex == null) {
                    calendarIndex = calendars.size();
                    calendarIndices.put(calendar.getId(), calendarIndex);
                    calendars.add(calendar);
                }
                tripCalendars[i] = calendarIndex;

                if (tripFlags != null) {
                    tripFlags[i] = flagsOf(trip);
                }
            }

            routes.add(new RouteTrips(entry.getKey(), travelMode, tripCalendars, tripFlags));
        }

        this.calendars = calendars.toArray(Calendar[]::new);
        this.scheduledCalendars = calendars.stream()
                .map(TimetableTripMaskProvider::asScheduled)
                .toArray(Calendar[]::new);
        this.routes = routes.toArray(RouteTrips[]::new);
    }

    /**
     * Gets the calendar a trip of RAPTOR runs by: a realtime trip runs on its service day, a trip of the timetable by
     * its calendar, except on the days its update changes it on.
     */
    private Calendar getCalendar(Trip trip, RealtimeTrips.@Nullable RealtimeTrip realtimeTrip) {
        if (realtimeTrip != null) {
            return new ServiceDayCalendar(realtimeTrip.id(), realtimeTrip.serviceDay());
        }
        Set<LocalDate> changedServiceDays = realtimeTrips.getChangedServiceDays(trip.getId());
        if (changedServiceDays.isEmpty()) {
            return trip.getCalendar();
        }
        return new CalendarExceptChanged(trip.getId(), trip.getCalendar(), changedServiceDays);
    }

    @Override
    public String getServiceIdForDate(LocalDate date) {
        return cache.getServiceIds(date).realtime();
    }

    @Override
    public String getServiceIdForDate(LocalDate date, QueryConfig queryConfig) {
        ServiceIds serviceIds = cache.getServiceIds(date);
        return queryConfig.isRealtime() ? serviceIds.realtime() : serviceIds.scheduled();
    }

    @Override
    public DayTripMask getDayTripMask(LocalDate date, QueryConfig queryConfig) {
        RouteTrips[] routes = this.routes;
        if (routes == null) {
            throw new IllegalStateException("Trip ids not set");
        }
        return buildTripMask(routes, date, getServiceIdForDate(date, queryConfig), queryConfig);
    }

    private DayTripMask buildTripMask(RouteTrips[] routes, LocalDate date, String serviceId, QueryConfig queryConfig) {
        validateQueryConfig(queryConfig);

        boolean hasTravelModeFilter = queryConfig.needsTravelModeFiltering();
        EnumSet<TravelMode> travelModes = mapToTravelModes(queryConfig.getTravelModes());
        int requiredFlags = 0;
        if (queryConfig.isWheelchairAccessible()) {
            requiredFlags |= WHEELCHAIR_ACCESSIBLE;
        }
        if (queryConfig.isBikeAllowed()) {
            requiredFlags |= BIKE_ALLOWED;
        }

        // ask each calendar once, then each trip reads the answer of its calendar
        Calendar[] dayCalendars = queryConfig.isRealtime() ? calendars : scheduledCalendars;
        boolean[] running = new boolean[dayCalendars.length];
        for (int i = 0; i < dayCalendars.length; i++) {
            running[i] = dayCalendars[i].isServiceAvailable(date);
        }

        Map<String, RouteTripMask> tripMasks = HashMap.newHashMap(routes.length);
        for (RouteTrips route : routes) {
            int[] tripCalendars = route.calendars();
            boolean[] tripMask = new boolean[tripCalendars.length];

            // no need for further checks if travel mode is not allowed
            if (!hasTravelModeFilter || travelModes.contains(route.travelMode())) {
                for (int i = 0; i < tripMask.length; i++) {
                    tripMask[i] = running[tripCalendars[i]] && route.hasFlags(i, requiredFlags);
                }
            }

            tripMasks.put(route.id(), new RouteTripMask(tripMask));
        }

        return new DayTripMask(serviceId, date, tripMasks);
    }

    private void validateQueryConfig(QueryConfig queryConfig) {
        if (queryConfig.isWheelchairAccessible() && !schedule.hasTripAccessibilityInformation()) {
            throw new IllegalArgumentException("Timetable does not contain wheelchair accessibility information");
        }
        if (queryConfig.isBikeAllowed() && !schedule.hasTripBikeInformation()) {
            throw new IllegalArgumentException("Timetable does not contain bike information");
        }
    }

    /**
     * The calendar of a realtime trip as scheduled: it never runs.
     */
    private enum NoServiceCalendar implements Calendar {
        INSTANCE;

        @Override
        public String getId() {
            return "none";
        }

        @Override
        public boolean isServiceAvailable(LocalDate date) {
            return false;
        }
    }

    /**
     * The calendar of a realtime trip: its service day alone.
     */
    private record ServiceDayCalendar(String realtimeTripId, LocalDate serviceDay) implements Calendar {

        @Override
        public String getId() {
            return "realtime:" + realtimeTripId;
        }

        @Override
        public boolean isServiceAvailable(LocalDate date) {
            return date.equals(serviceDay);
        }
    }

    /**
     * The calendar of a trip of the timetable that its update changes on some of its service days, on which it does not
     * run as scheduled.
     */
    private record CalendarExceptChanged(String tripId, Calendar calendar,
                                         Set<LocalDate> changedServiceDays) implements Calendar {

        @Override
        public String getId() {
            return "scheduled:" + tripId;
        }

        @Override
        public boolean isServiceAvailable(LocalDate date) {
            return !changedServiceDays.contains(date) && calendar.isServiceAvailable(date);
        }
    }

    /**
     * The service ids of a date: as scheduled, and with the realtime update, which differs only on a date with
     * changes.
     */
    private record ServiceIds(String scheduled, String realtime) {
    }

    /**
     * The trips of a RAPTOR route in RAPTOR's order: the index of each trip's calendar and, if the timetable has
     * wheelchair or bike information, each trip's flags. The travel mode is the one of the route's first trip.
     */
    private record RouteTrips(String id, @Nullable TravelMode travelMode, int[] calendars, byte @Nullable [] flags) {

        boolean hasFlags(int trip, int requiredFlags) {
            return requiredFlags == 0 || (flags != null && (flags[trip] & requiredFlags) == requiredFlags);
        }
    }

    /**
     * Caches the service ids, of the active services (= timetable calendars), per date.
     */
    private class MaskCache {
        private final EvictionCache<LocalDate, ServiceIds> serviceIds;

        /**
         * @param cacheSize the number of service days whose stop times the router caches.
         * @param strategy  the cache eviction strategy.
         */
        MaskCache(int cacheSize, EvictionCache.Strategy strategy) {
            serviceIds = new EvictionCache<>(Math.min(365, cacheSize * 20), strategy);
        }

        ServiceIds getServiceIds(LocalDate date) {
            return serviceIds.computeIfAbsent(date, () -> getServiceIdsFromSchedule(date));
        }

        // get all active calendars from the timetable for given date, serves as key for caching raptor instances; the
        // trips of a date with realtime updates run as on no other date, unless they run as scheduled
        private ServiceIds getServiceIdsFromSchedule(LocalDate date) {
            String activeServices = schedule.getCalendars()
                    .values()
                    .stream()
                    .filter(calendar -> calendar.isServiceAvailable(date))
                    .map(org.naviqore.timetable.model.Calendar::getId)
                    .collect(Collectors.joining(","));
            String realtime = realtimeTrips.hasChanges(date) ? activeServices + "|realtime:" + date : activeServices;
            return new ServiceIds(activeServices, realtime);
        }

        // clear the cache, needs to be called when the timetable changes
        private void clear() {
            serviceIds.clear();
        }

    }

}
