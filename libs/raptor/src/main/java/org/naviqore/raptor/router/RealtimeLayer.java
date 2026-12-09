package org.naviqore.raptor.router;

import org.jspecify.annotations.Nullable;
import org.naviqore.raptor.TravelMode;
import org.naviqore.utils.cache.EvictionCache;

import java.time.LocalDate;
import java.util.*;

/**
 * The trips that run otherwise than scheduled by a realtime update, as a layer over a router, which stays as it was
 * built: a router routes with a layer (see {@link RaptorRouter#withRealtime(RealtimeLayer)}), and each update builds a
 * layer of its own, which replaces the one before as a whole while the queries on that one go on.
 * <p>
 * A trip changed on a service day runs that day as a realtime trip of its own: at the stops of its route, at their
 * expected times, and without boarding or alighting at a stop it skips. Its scheduled trip does not run that day, nor
 * does a canceled trip.
 * <p>
 * The layer holds the realtime trips of each route of the router in realtime routes, split as the router splits a route
 * whose trips overtake one another or let passengers board and alight at other stops (see {@link RouteBuilder}), and
 * orders them among the routes of the router as the router orders its routes. So it routes as a router built with the
 * realtime trips would, to the order in which it scans routes and so picks among equal journeys: the trip transfers
 * apply to the realtime trips as to their scheduled trips (see {@link TripTransfers#withRealtimeRoutes}), and on the
 * days it changes, the layer has stop times of its own, which it caches, so that they go when it goes (see
 * {@link StopTimeProvider}). It shares the rest with the router: the stop times of the scheduled trips, the walks, and
 * the rules of the trip transfers of the routes of the router.
 */
public final class RealtimeLayer {

    /**
     * No realtime update: every trip runs as scheduled.
     */
    public static final RealtimeLayer NONE = new RealtimeLayer(null, 0, Set.of());

    private static final int NO_ROUTE = -1;
    // the realtime routes of a route are named after it, which orders them among the routes as a router would
    private static final String REALTIME_SUFFIX = "@realtime";

    // what the layer routes with, or null if it changes no trip
    private final @Nullable RealtimeData data;
    private final int numberOfTrips;
    private final Set<LocalDate> serviceDays;

    private RealtimeLayer(@Nullable RealtimeData data, int numberOfTrips, Set<LocalDate> serviceDays) {
        this.data = data;
        this.numberOfTrips = numberOfTrips;
        this.serviceDays = serviceDays;
    }

    /**
     * The number of realtime trips, of all service days.
     */
    public int numberOfTrips() {
        return numberOfTrips;
    }

    /**
     * The service days with a realtime trip or a scheduled trip switched off.
     */
    public Set<LocalDate> getServiceDays() {
        return serviceDays;
    }

    /**
     * Whether no trip runs otherwise than scheduled.
     */
    public boolean isEmpty() {
        return data == null;
    }

    /**
     * What the layer routes with, or null if it changes no trip.
     */
    @Nullable RealtimeData data() {
        return data;
    }

    /**
     * Builds a realtime layer over a router: switches scheduled trips off on their service days, and adds realtime
     * trips with their calls, see {@link RaptorRouter#realtimeLayerBuilder()}.
     */
    public static final class Builder {

        private final RaptorRouter router;
        private final int stopTimeCacheSize;
        private final EvictionCache.Strategy stopTimeCacheStrategy;
        private final Map<String, TripBuilder> trips = new LinkedHashMap<>();
        private final Map<LocalDate, Map<String, SortedSet<Integer>>> switchedOff = new HashMap<>();

        /**
         * @param router                the router.
         * @param stopTimeCacheSize     the number of days the layer caches the stop times of.
         * @param stopTimeCacheStrategy how the layer evicts them.
         */
        Builder(RaptorRouter router, int stopTimeCacheSize, EvictionCache.Strategy stopTimeCacheStrategy) {
            this.router = router;
            this.stopTimeCacheSize = stopTimeCacheSize;
            this.stopTimeCacheStrategy = stopTimeCacheStrategy;
        }

        /**
         * Switches a scheduled trip off on a service day: it does not run that day, as when it is canceled.
         *
         * @param routeId    the id of the route of the trip in the router.
         * @param tripId     the id of the trip.
         * @param serviceDay the service day.
         */
        public Builder switchOff(String routeId, String tripId, LocalDate serviceDay) {
            switchOff(routeId, router.tripPosition(routeId, tripId), serviceDay);
            return this;
        }

        /**
         * Adds a realtime trip, which runs a scheduled trip on a service day in its place: it switches the scheduled
         * trip off that day. Its calls follow, one at each stop of the route, see {@link #addStopTime}.
         *
         * @param id                   the id of the realtime trip, which the legs on it name.
         * @param routeId              the id of the route of the scheduled trip in the router.
         * @param scheduledTripId      the id of the scheduled trip.
         * @param serviceDay           the service day.
         * @param travelMode           the travel mode of the trip.
         * @param wheelchairAccessible whether the trip is wheelchair accessible.
         * @param bikeAllowed          whether bikes are allowed on the trip.
         */
        public Builder addTrip(String id, String routeId, String scheduledTripId, LocalDate serviceDay,
                               TravelMode travelMode, boolean wheelchairAccessible, boolean bikeAllowed) {
            if (trips.containsKey(id)) {
                throw new IllegalArgumentException("Realtime trip " + id + " already exists");
            }
            int position = router.tripPosition(routeId, scheduledTripId);
            switchOff(routeId, position, serviceDay);

            // the RAPTOR route of the scheduled trip: the trips of a route are those of its RAPTOR routes in turn
            int routeIdx = NO_ROUTE;
            for (int raptorRouteIdx : Objects.requireNonNull(router.getLookup().routes().get(routeId))) {
                int numberOfTrips = router.getRouteTraversal().routes()[raptorRouteIdx].numberOfTrips();
                if (position < numberOfTrips) {
                    routeIdx = raptorRouteIdx;
                    break;
                }
                position -= numberOfTrips;
            }

            int wheelchair = wheelchairAccessible ? RealtimeRoutes.WHEELCHAIR_ACCESSIBLE : 0;
            byte flags = (byte) (wheelchair | (bikeAllowed ? RealtimeRoutes.BIKE_ALLOWED : 0));
            trips.put(id, new TripBuilder(id, routeIdx, position, serviceDay, travelMode, flags, new ArrayList<>()));
            return this;
        }

        /**
         * Adds the next call of a realtime trip.
         *
         * @param tripId    the id of the realtime trip.
         * @param stopId    the id of the stop.
         * @param arrival   the arrival, in seconds from the start of the service day, twelve hours before its noon.
         * @param departure the departure, in seconds from the start of the service day.
         * @param boarding  whether passengers can board, false where the trip skips the stop.
         * @param alighting whether passengers can alight, false where the trip skips the stop.
         */
        public Builder addStopTime(String tripId, String stopId, int arrival, int departure, boolean boarding,
                                   boolean alighting) {
            TripBuilder trip = trips.get(tripId);
            if (trip == null) {
                throw new IllegalArgumentException("Realtime trip " + tripId + " does not exist");
            }
            Integer stopIdx = router.getLookup().stops().get(stopId);
            if (stopIdx == null) {
                throw new IllegalArgumentException("Stop " + stopId + " does not exist");
            }
            if (arrival > departure) {
                throw new IllegalArgumentException("Arrival must not be after departure at stop " + stopId);
            }
            trip.calls().add(new Call(stopIdx, arrival, departure, boarding, alighting));
            return this;
        }

        /**
         * Switches the trip at a position in the trip mask of its route off on a service day.
         */
        private void switchOff(String routeId, int position, LocalDate serviceDay) {
            switchedOff.computeIfAbsent(serviceDay, _ -> new HashMap<>())
                    .computeIfAbsent(routeId, _ -> new TreeSet<>())
                    .add(position);
        }

        /**
         * Builds the layer: the realtime routes of the realtime trips, by the route of their scheduled trips, and with
         * them the routes, stops and trip transfers of the layer.
         *
         * @throws IllegalArgumentException if a realtime trip does not call at the stops of its route, or arrives at a
         *                                  stop before it leaves the stop before.
         */
        public RealtimeLayer build() {
            Map<LocalDate, Map<String, int[]>> switchedOffTrips = new HashMap<>();
            switchedOff.forEach((serviceDay, routes) -> {
                Map<String, int[]> positions = HashMap.newHashMap(routes.size());
                routes.forEach((routeId, set) -> positions.put(routeId,
                        set.stream().mapToInt(Integer::intValue).toArray()));
                switchedOffTrips.put(serviceDay, positions);
            });
            Set<LocalDate> realtimeDays = new HashSet<>();
            trips.values().forEach(trip -> realtimeDays.add(trip.serviceDay()));
            Set<LocalDate> serviceDays = new TreeSet<>(realtimeDays);
            serviceDays.addAll(switchedOffTrips.keySet());
            if (serviceDays.isEmpty()) {
                return new RealtimeLayer(null, 0, Set.of());
            }

            List<RealtimeContainer> containers = buildContainers();
            RouteTraversal scheduled = router.getRouteTraversal();
            int[] order = orderRoutes(containers);
            int[] routeIndices = new int[scheduled.routes().length];
            int[] realtimeRouteIndices = new int[containers.size()];
            for (int routeIdx = 0; routeIdx < order.length; routeIdx++) {
                if (order[routeIdx] < routeIndices.length) {
                    routeIndices[order[routeIdx]] = routeIdx;
                } else {
                    realtimeRouteIndices[order[routeIdx] - routeIndices.length] = routeIdx;
                }
            }

            int[][] scheduledRoutes = new int[containers.size()][];
            int[][] scheduledPositions = new int[containers.size()][];
            LocalDate[][] tripServiceDays = new LocalDate[containers.size()][];
            TravelMode[][] travelModes = new TravelMode[containers.size()][];
            byte[][] flags = new byte[containers.size()][];
            for (int route = 0; route < containers.size(); route++) {
                List<TripBuilder> routeTrips = containers.get(route)
                        .container()
                        .trips()
                        .keySet()
                        .stream()
                        .map(trips::get)
                        .map(Objects::requireNonNull)
                        .toList();
                scheduledRoutes[route] = routeTrips.stream().mapToInt(trip -> routeIndices[trip.routeIdx()]).toArray();
                scheduledPositions[route] = routeTrips.stream().mapToInt(TripBuilder::position).toArray();
                tripServiceDays[route] = routeTrips.stream().map(TripBuilder::serviceDay).toArray(LocalDate[]::new);
                travelModes[route] = routeTrips.stream().map(TripBuilder::travelMode).toArray(TravelMode[]::new);
                flags[route] = new byte[routeTrips.size()];
                for (int trip = 0; trip < routeTrips.size(); trip++) {
                    flags[route][trip] = routeTrips.get(trip).flags();
                }
            }
            RealtimeRoutes realtimeRoutes = new RealtimeRoutes(routeIndices, realtimeRouteIndices, scheduledRoutes,
                    scheduledPositions, tripServiceDays, travelModes, flags, Map.copyOf(switchedOffTrips),
                    Set.copyOf(realtimeDays));

            // without realtime routes, the layer routes with the routes of the router
            RealtimeData data;
            if (containers.isEmpty()) {
                data = new RealtimeData(router, router.getLookup(), router.getStopContext(), scheduled,
                        router.getTripTransfers(), realtimeRoutes, stopTimeCacheSize, stopTimeCacheStrategy);
            } else {
                RouteTraversal routeTraversal = buildRouteTraversal(containers, order);
                StopContext stopContext = buildStopContext(routeTraversal, routeIndices);
                TripTransfers tripTransfers = router.getTripTransfers()
                        .withRealtimeRoutes(stopContext, routeTraversal, realtimeRoutes);
                data = new RealtimeData(router, buildLookup(routeIndices),
                        RaptorRouterBuilder.addSlots(stopContext, tripTransfers), routeTraversal, tripTransfers,
                        realtimeRoutes, stopTimeCacheSize, stopTimeCacheStrategy);
            }

            return new RealtimeLayer(data, trips.size(), Collections.unmodifiableSet(serviceDays));
        }

        /**
         * Builds the realtime routes: the realtime trips of each route of the router, with those of all its RAPTOR
         * routes, held in route containers as the router holds trips (see {@link RouteBuilder}), in the order the
         * router orders its route containers.
         */
        private List<RealtimeContainer> buildContainers() {
            RouteTraversal scheduled = router.getRouteTraversal();
            Map<String, List<TripBuilder>> routeTrips = new TreeMap<>();
            for (TripBuilder trip : trips.values()) {
                routeTrips.computeIfAbsent(scheduled.routes()[trip.routeIdx()].id(), _ -> new ArrayList<>()).add(trip);
            }

            Stop[] stops = router.getStopContext().stops();
            List<RealtimeContainer> containers = new ArrayList<>();
            routeTrips.forEach((routeId, tripsOfRoute) -> {
                // the RAPTOR routes of a route call at its stops
                int routeIdx = tripsOfRoute.getFirst().routeIdx();
                Route route = scheduled.routes()[routeIdx];
                int firstRouteStopIdx = scheduled.firstRouteStops()[routeIdx];
                int[] stopIndices = Arrays.copyOfRange(scheduled.routeStops(), firstRouteStopIdx,
                        firstRouteStopIdx + scheduled.numberOfStops(routeIdx));
                List<String> stopIds = Arrays.stream(stopIndices).mapToObj(stopIdx -> stops[stopIdx].id()).toList();

                RouteBuilder routeBuilder = new RouteBuilder(routeId + REALTIME_SUFFIX, route.zoneId(), stopIds);
                for (TripBuilder trip : tripsOfRoute) {
                    List<Call> calls = trip.calls();
                    boolean callsAtStops = calls.size() == stopIndices.length;
                    for (int offset = 0; callsAtStops && offset < stopIndices.length; offset++) {
                        callsAtStops = calls.get(offset).stopIdx() == stopIndices[offset];
                    }
                    if (!callsAtStops) {
                        throw new IllegalArgumentException(
                                "Realtime trip " + trip.id() + " does not call at the stops of route " + routeId);
                    }

                    routeBuilder.addTrip(trip.id());
                    for (int offset = 0; offset < stopIndices.length; offset++) {
                        Call call = calls.get(offset);
                        routeBuilder.addStopTime(trip.id(), offset, stopIds.get(offset),
                                new StopTime(call.arrival(), call.departure()), call.boarding(), call.alighting());
                    }
                }
                for (RouteBuilder.RouteContainer container : routeBuilder.build(router.dayLengths(route.zoneId()))) {
                    containers.add(new RealtimeContainer(container, stopIndices));
                }
            });
            containers.sort(Comparator.comparing(RealtimeContainer::container));

            return containers;
        }

        /**
         * Orders the routes of the layer as the router orders its route containers (see {@link RouteBuilder}): by the
         * departure of their first trip, by id, and by the id of their first trip. The routes of the router keep their
         * order.
         *
         * @return for each route of the layer, the index of the route of the router, or the number of routes of the
         *         router plus the number of the realtime route.
         */
        private int[] orderRoutes(List<RealtimeContainer> containers) {
            RouteTraversal scheduled = router.getRouteTraversal();
            int numberOfRouterRoutes = scheduled.routes().length;
            int[] order = new int[numberOfRouterRoutes + containers.size()];
            int routeIdx = 0;
            int route = 0;
            for (int i = 0; i < order.length; i++) {
                boolean routerFirst = route == containers.size();
                if (!routerFirst && routeIdx < numberOfRouterRoutes) {
                    RouteKey realtimeKey = RouteKey.of(containers.get(route).container());
                    routerFirst = RouteKey.ORDER.compare(RouteKey.of(scheduled, routeIdx), realtimeKey) < 0;
                }
                order[i] = routerFirst ? routeIdx++ : numberOfRouterRoutes + route++;
            }

            return order;
        }

        /**
         * Builds the routes of the layer in their order: those of the router, whose stop times stay in those of the
         * router, and the realtime routes, whose stop times are laid out as those of the router in an array of their
         * own.
         */
        private RouteTraversal buildRouteTraversal(List<RealtimeContainer> containers, int[] order) {
            RouteTraversal scheduled = router.getRouteTraversal();
            int numberOfRouterRoutes = scheduled.routes().length;
            int numberOfRoutes = order.length;
            int realtimeRouteStops = 0;
            int realtimeStopTimes = 2;
            for (RealtimeContainer container : containers) {
                int numberOfStops = container.stopIndices().length;
                realtimeRouteStops += numberOfStops;
                realtimeStopTimes += 2 + 2 * numberOfStops * container.container().trips().size();
            }

            Route[] routes = new Route[numberOfRoutes];
            int[] firstRouteStops = new int[numberOfRoutes + 1];
            int[] routeStops = new int[scheduled.routeStops().length + realtimeRouteStops];
            boolean[] boarding = new boolean[routeStops.length];
            boolean[] alighting = new boolean[routeStops.length];
            boolean[] realtimeRoutes = new boolean[numberOfRoutes];
            int[] stopTimes = new int[realtimeStopTimes];

            // placeholders as in the stop times of the router, also before the trips of each route
            stopTimes[0] = RaptorTripMaskProvider.RouteTripMask.NO_TRIP;
            stopTimes[1] = RaptorTripMaskProvider.RouteTripMask.NO_TRIP;
            int routeStopCnt = 0;
            int stopTimeCnt = 2;
            for (int routeIdx = 0; routeIdx < numberOfRoutes; routeIdx++) {
                firstRouteStops[routeIdx] = routeStopCnt;
                if (order[routeIdx] < numberOfRouterRoutes) {
                    int routerRouteIdx = order[routeIdx];
                    int firstRouteStop = scheduled.firstRouteStops()[routerRouteIdx];
                    int numberOfStops = scheduled.numberOfStops(routerRouteIdx);
                    routes[routeIdx] = scheduled.routes()[routerRouteIdx];
                    System.arraycopy(scheduled.routeStops(), firstRouteStop, routeStops, routeStopCnt, numberOfStops);
                    System.arraycopy(scheduled.boardingAllowed(), firstRouteStop, boarding, routeStopCnt,
                            numberOfStops);
                    System.arraycopy(scheduled.alightingAllowed(), firstRouteStop, alighting, routeStopCnt,
                            numberOfStops);
                    routeStopCnt += numberOfStops;
                    continue;
                }

                RealtimeContainer realtimeContainer = containers.get(order[routeIdx] - numberOfRouterRoutes);
                RouteBuilder.RouteContainer container = realtimeContainer.container();
                realtimeRoutes[routeIdx] = true;
                routes[routeIdx] = new Route(container.id(), container.zoneId(), stopTimeCnt, container.trips().size(),
                        container.trips().keySet().toArray(new String[0]));
                stopTimes[stopTimeCnt++] = RaptorTripMaskProvider.RouteTripMask.NO_TRIP;
                stopTimes[stopTimeCnt++] = RaptorTripMaskProvider.RouteTripMask.NO_TRIP;
                int[] stopIndices = realtimeContainer.stopIndices();
                for (int position = 0; position < stopIndices.length; position++) {
                    routeStops[routeStopCnt] = stopIndices[position];
                    boarding[routeStopCnt] = container.boarding(position);
                    alighting[routeStopCnt] = container.alighting(position);
                    routeStopCnt++;
                }
                for (StopTime[] tripStopTimes : container.trips().values()) {
                    for (StopTime stopTime : tripStopTimes) {
                        stopTimes[stopTimeCnt++] = stopTime.arrival();
                        stopTimes[stopTimeCnt++] = stopTime.departure();
                    }
                }
            }
            firstRouteStops[numberOfRoutes] = routeStopCnt;

            return new RouteTraversal(scheduled.stopTimes(), routes, firstRouteStops, routeStops, boarding, alighting,
                    realtimeRoutes, stopTimes);
        }

        /**
         * Builds the stops of the layer, without slots: those of the router, each served by its routes and the realtime
         * routes that call at it, by their index among the routes of the layer.
         */
        private StopContext buildStopContext(RouteTraversal routeTraversal, int[] routeIndices) {
            StopContext scheduled = router.getStopContext();
            int numberOfStops = router.getLookup().stops().size();
            int numberOfRoutes = routeTraversal.routes().length;
            int[] firstRouteStops = routeTraversal.firstRouteStops();

            // the realtime routes at each stop, each once, by their index
            int[] realtimeRoutesAt = new int[numberOfStops + 1];
            int[] lastRoute = new int[numberOfStops];
            Arrays.fill(lastRoute, NO_ROUTE);
            for (int routeIdx = 0; routeIdx < numberOfRoutes; routeIdx++) {
                if (!routeTraversal.realtimeRoutes()[routeIdx]) {
                    continue;
                }
                for (int i = firstRouteStops[routeIdx]; i < firstRouteStops[routeIdx + 1]; i++) {
                    int stopIdx = routeTraversal.routeStops()[i];
                    if (lastRoute[stopIdx] != routeIdx) {
                        lastRoute[stopIdx] = routeIdx;
                        realtimeRoutesAt[stopIdx + 1]++;
                    }
                }
            }
            for (int stopIdx = 0; stopIdx < numberOfStops; stopIdx++) {
                realtimeRoutesAt[stopIdx + 1] += realtimeRoutesAt[stopIdx];
            }
            int[] realtimeStopRoutes = new int[realtimeRoutesAt[numberOfStops]];
            int[] next = Arrays.copyOf(realtimeRoutesAt, numberOfStops);
            Arrays.fill(lastRoute, NO_ROUTE);
            for (int routeIdx = 0; routeIdx < numberOfRoutes; routeIdx++) {
                if (!routeTraversal.realtimeRoutes()[routeIdx]) {
                    continue;
                }
                for (int i = firstRouteStops[routeIdx]; i < firstRouteStops[routeIdx + 1]; i++) {
                    int stopIdx = routeTraversal.routeStops()[i];
                    if (lastRoute[stopIdx] != routeIdx) {
                        lastRoute[stopIdx] = routeIdx;
                        realtimeStopRoutes[next[stopIdx]++] = routeIdx;
                    }
                }
            }

            // the routes of each stop by their index, as in the router
            Stop[] scheduledStops = scheduled.stops();
            int[] scheduledStopRoutes = scheduled.stopRoutes();
            Stop[] stops = new Stop[numberOfStops];
            int[] stopRoutes = new int[scheduledStopRoutes.length + realtimeStopRoutes.length];
            int stopRouteCnt = 0;
            for (int stopIdx = 0; stopIdx < numberOfStops; stopIdx++) {
                Stop stop = scheduledStops[stopIdx];
                int numberOfRealtimeRoutes = realtimeRoutesAt[stopIdx + 1] - realtimeRoutesAt[stopIdx];
                stops[stopIdx] = new Stop(stop.id(), stopRouteCnt, stop.numberOfRoutes() + numberOfRealtimeRoutes,
                        stop.sameStopTransferTime(), stop.refusesTransfers(), stop.transferIdx(),
                        stop.numberOfTransfers(), stop.reverseTransferIdx(), stop.numberOfReverseTransfers());
                int firstStopRoute = stopRouteCnt;
                for (int i = stop.stopRouteIdx(); i < stop.stopRouteIdx() + stop.numberOfRoutes(); i++) {
                    stopRoutes[stopRouteCnt++] = routeIndices[scheduledStopRoutes[i]];
                }
                System.arraycopy(realtimeStopRoutes, realtimeRoutesAt[stopIdx], stopRoutes, stopRouteCnt,
                        numberOfRealtimeRoutes);
                stopRouteCnt += numberOfRealtimeRoutes;
                Arrays.sort(stopRoutes, firstStopRoute, stopRouteCnt);
            }

            return new StopContext(scheduled.transfers(), scheduled.reverseTransfers(), stops, stopRoutes);
        }

        /**
         * Builds the look-up of the layer: the routes of the router by their index among the routes of the layer.
         */
        private Lookup buildLookup(int[] routeIndices) {
            Lookup lookup = router.getLookup();
            Map<String, int[]> routes = HashMap.newHashMap(lookup.routes().size());
            lookup.routes()
                    .forEach((routeId, indices) -> routes.put(routeId,
                            Arrays.stream(indices).map(routeIdx -> routeIndices[routeIdx]).toArray()));

            return new Lookup(lookup.stops(), routes, lookup.routeTripIds());
        }

        private record Call(int stopIdx, int arrival, int departure, boolean boarding, boolean alighting) {
        }

        /**
         * A realtime trip being built.
         *
         * @param routeIdx the RAPTOR route of its scheduled trip in the router.
         * @param position the position of its scheduled trip on that route.
         */
        private record TripBuilder(String id, int routeIdx, int position, LocalDate serviceDay, TravelMode travelMode,
                                   byte flags, List<Call> calls) {
        }

        /**
         * A route container of realtime trips, of the trips of a route of the router.
         *
         * @param stopIndices the stops of the route.
         */
        private record RealtimeContainer(RouteBuilder.RouteContainer container, int[] stopIndices) {
        }

        /**
         * What orders route containers, see {@link RouteBuilder.RouteContainer}.
         *
         * @param departure   the departure of the first trip at the first stop.
         * @param id          the id of the route.
         * @param firstTripId the id of the first trip.
         */
        private record RouteKey(int departure, String id, String firstTripId) {

            private static final Comparator<RouteKey> ORDER = Comparator.comparingInt(RouteKey::departure)
                    .thenComparing(RouteKey::id)
                    .thenComparing(RouteKey::firstTripId);

            private static RouteKey of(RouteTraversal routeTraversal, int routeIdx) {
                Route route = routeTraversal.routes()[routeIdx];
                // the stop times of a route start with two placeholders, then those of its first trip
                return new RouteKey(routeTraversal.stopTimes()[route.firstStopTimeIdx() + 3], route.id(),
                        route.tripIds()[0]);
            }

            private static RouteKey of(RouteBuilder.RouteContainer container) {
                Map.Entry<String, StopTime[]> firstTrip = container.trips().firstEntry();
                return new RouteKey(firstTrip.getValue()[0].departure(), container.id(), firstTrip.getKey());
            }
        }
    }
}
