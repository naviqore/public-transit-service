package org.naviqore.raptor.router;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.naviqore.raptor.TimeType;

import java.util.*;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.naviqore.raptor.router.QueryState.NO_INDEX;

/**
 * The transfers between particular routes or trips, compiled for the search (see {@link TripTransfer}).
 * <p>
 * A trip transfer applies between the routes of the router at two stops, or at one: from the trips of one route
 * arriving at a stop to the trips of another route departing from a stop. The trip transfers of such a pair of routes
 * at a pair of stops form a group. In a group, the most specific trip transfer applies to a pair of trips, and where
 * none does, the walk or the same stop transfer time of the stops.
 * <p>
 * The search changes along a group from every trip of its route that reaches the stop the group starts at (routing
 * backward, that leaves the stop it ends at), see {@link RouteScanner}. A group is restrictive if a trip transfer of it
 * refuses a change, or takes longer than the stop, that the stop allows. An arrival on a route with a restrictive group
 * is kept apart from the arrivals at the stop, in a slot of its own: an index after the stops, which the query state
 * and the search treat like a stop with the id, routes and walks of the stop. So a trip transfer never hides an arrival
 * on another route that changes as the stop allows. A walk from such an arrival to a stop a restrictive group of its
 * route ends at lands in a slot too. Any other arrival can change as the stop allows, and stays at the stop. A route is
 * boarded by the walks and same stop transfer times of a stop after the arrivals at the stop and in its slots, except
 * after an arrival on a trip that a trip transfer of a restrictive group to the route applies to: that trip changes by
 * the rules of the group.
 * <p>
 * The trip transfers of a realtime layer are those of its router, with groups derived for its realtime routes, see
 * {@link #withRealtimeRoutes}.
 */
@Slf4j
final class TripTransfers {

    /**
     * The trip transfer takes no time and no minimum transfer duration: the rider stays in the vehicle.
     */
    static final int IN_SEAT = -1;
    /**
     * The trip transfer is not possible.
     */
    static final int NOT_POSSIBLE = -2;
    /**
     * The trip transfer takes the time of the stops, as if they did not refuse transfers.
     */
    static final int STOP_TIME = -3;
    /**
     * No trip transfer applies: the walk or the same stop transfer time of the stops does.
     */
    static final int DEFAULT = -4;

    private static final int FORWARD = 0;
    private static final int BACKWARD = 1;
    private static final Group[] NO_GROUPS = new Group[0];
    private static final int[] NO_SLOTS = new int[0];
    private static final int[] NO_OFFSETS = new int[0];
    private static final boolean[] NO_CALLS = new boolean[0];
    // the order of the groups by their stops and routes: from stop, from route, to stop and to route
    private static final Comparator<Group> KEY_ORDER = Comparator.comparingInt((Group group) -> group.fromStopIdx)
            .thenComparingInt(group -> group.fromRouteIdx)
            .thenComparingInt(group -> group.toStopIdx)
            .thenComparingInt(group -> group.toRouteIdx);

    private final int numberOfStops;
    private final int numberOfGroups;
    // the groups in the order of their stops and routes, see Builder, which a realtime layer derives groups from
    private final List<Group> orderedGroups;
    // per slot: the stop it is at, the routes a group of its arrival ends at there, sorted, and those groups
    private final int[] slotStops;
    private final int[][] governedRoutes;
    private final Group[][] governingGroups;
    // per slot of an arrival: where each walk of its stop lands, by the walk's offset among them, and the walks that
    // land in slots of its own
    private final int[][] walkTargets;
    private final int[][] walksToOwnSlots;
    // per direction and route stop: the slot of the arrivals of the route there, and the groups it starts
    private final int[][] arrivalSlots;
    private final Group[][][] groups;
    // per direction and stop: the slots at the stop
    private final int[][][] stopSlots;
    // per direction: the routes with a stop that has slots or starts groups, and those route stops
    private final boolean[][] routesWithTransfers;
    private final BitSet[] routeStopsWithTransfers;
    // per direction: the routes with a trip that a trip transfer from them names (routing backward: to them)
    private final boolean[][] routesNamingTrips;

    private TripTransfers(int numberOfStops, List<Group> orderedGroups, int[] slotStops, int[][] governedRoutes,
                          Group[][] governingGroups, int[][] walkTargets, int[][] walksToOwnSlots, int[][] arrivalSlots,
                          Group[][][] groups, int[][][] stopSlots, boolean[][] routesWithTransfers,
                          BitSet[] routeStopsWithTransfers, boolean[][] routesNamingTrips) {
        this.numberOfStops = numberOfStops;
        this.numberOfGroups = orderedGroups.size();
        this.orderedGroups = orderedGroups;
        this.slotStops = slotStops;
        this.governedRoutes = governedRoutes;
        this.governingGroups = governingGroups;
        this.walkTargets = walkTargets;
        this.walksToOwnSlots = walksToOwnSlots;
        this.arrivalSlots = arrivalSlots;
        this.groups = groups;
        this.stopSlots = stopSlots;
        this.routesWithTransfers = routesWithTransfers;
        this.routeStopsWithTransfers = routeStopsWithTransfers;
        this.routesNamingTrips = routesNamingTrips;
    }

    /**
     * Without any trip transfer.
     */
    static TripTransfers none(int numberOfStops, int numberOfRouteStops, int numberOfRoutes) {
        return new TripTransfers(numberOfStops, List.of(), NO_SLOTS, new int[0][], new Group[0][], new int[0][],
                new int[0][],
                new int[][]{filled(numberOfRouteStops), filled(numberOfRouteStops)}, new Group[2][][], new int[2][][],
                new boolean[][]{new boolean[numberOfRoutes], new boolean[numberOfRoutes]},
                new BitSet[]{new BitSet(), new BitSet()},
                new boolean[][]{new boolean[numberOfRoutes], new boolean[numberOfRoutes]});
    }

    private static int[] filled(int size) {
        int[] array = new int[size];
        Arrays.fill(array, NO_INDEX);
        return array;
    }

    private static int direction(TimeType timeType) {
        return timeType == TimeType.DEPARTURE ? FORWARD : BACKWARD;
    }

    /**
     * Whether a call of a route can be boarded at for a change, or for the route a group starts from, left.
     */
    private static boolean isRegular(RouteTraversal routeTraversal, int routeStopIdx, boolean to) {
        return (to ? routeTraversal.boardingAllowed() : routeTraversal.alightingAllowed())[routeStopIdx];
    }

    /**
     * Finds where a route calls at a stop: the positions it picks up passengers at, but not at its end, or for the
     * route a group starts from, those it sets them down at, but not at its start. A group that lets the rider stay on
     * board takes every call but the end (start), as staying on board is neither.
     *
     * @param to whether the route is the one the group ends at.
     */
    private static int[] findOffsets(Group group, boolean to, RouteTraversal routeTraversal) {
        int routeIdx = to ? group.toRouteIdx : group.fromRouteIdx;
        int stopIdx = to ? group.toStopIdx : group.fromStopIdx;
        int numberOfStops = routeTraversal.numberOfStops(routeIdx);
        return IntStream.range(to ? 0 : 1, to ? numberOfStops - 1 : numberOfStops).filter(offset -> {
            int routeStopIdx = routeTraversal.firstRouteStops()[routeIdx] + offset;
            return routeTraversal.routeStops()[routeStopIdx] == stopIdx && (group.inSeat || isRegular(routeTraversal,
                    routeStopIdx, to));
        }).toArray();
    }

    private static boolean[] findRegularCalls(Group group, int[] offsets, boolean to, RouteTraversal routeTraversal) {
        int firstRouteStopIdx = routeTraversal.firstRouteStops()[to ? group.toRouteIdx : group.fromRouteIdx];
        boolean[] regular = new boolean[offsets.length];
        for (int i = 0; i < offsets.length; i++) {
            regular[i] = isRegular(routeTraversal, firstRouteStopIdx + offsets[i], to);
        }
        return regular;
    }

    /**
     * Sets where the routes of a complete group call at its stops, see {@link #findOffsets}.
     */
    private static void setCalls(Group group, RouteTraversal routeTraversal) {
        group.toOffsets = findOffsets(group, true, routeTraversal);
        group.fromOffsets = findOffsets(group, false, routeTraversal);
        group.toBoarding = findRegularCalls(group, group.toOffsets, true, routeTraversal);
        group.fromAlighting = findRegularCalls(group, group.fromOffsets, false, routeTraversal);
    }

    /**
     * Marks the routes with trips that a trip transfer from them names, and routing backward to them.
     */
    private static void nameTrips(Collection<Group> groups, boolean[][] routesNamingTrips) {
        for (Group group : groups) {
            routesNamingTrips[FORWARD][group.fromRouteIdx] |= group.fromPositions.length > 0;
            routesNamingTrips[BACKWARD][group.toRouteIdx] |= group.toPositions.length > 0;
        }
    }

    /**
     * Assembles complete groups for the search: the groups each route stop starts, the slots of the arrivals of the
     * routes with restrictive groups and of the walks from them, and the routes and route stops that take part in trip
     * transfers.
     *
     * @param orderedGroups     the groups in the order of their stops and routes, see {@link Builder}.
     * @param stopContext       the stops, without slots.
     * @param routeTraversal    the routes.
     * @param routesNamingTrips per direction, the routes with trips that a trip transfer from them names (routing
     *                          backward: to them).
     */
    private static TripTransfers assemble(List<Group> orderedGroups, StopContext stopContext,
                                          RouteTraversal routeTraversal, boolean[][] routesNamingTrips) {
        int numberOfStops = stopContext.stops().length;
        int numberOfRouteStops = routeTraversal.routeStops().length;
        int numberOfRoutes = routeTraversal.routes().length;
        if (orderedGroups.isEmpty()) {
            return none(numberOfStops, numberOfRouteStops, numberOfRoutes);
        }

        // the origins of the groups: forward the route at the stop a group starts at, backward the one it ends at
        Map<List<Integer>, List<Group>> forwardGroups = new LinkedHashMap<>();
        Map<List<Integer>, List<Group>> backwardGroups = new LinkedHashMap<>();
        for (Group group : orderedGroups) {
            List<Integer> forwardOrigin = List.of(group.fromStopIdx, group.fromRouteIdx);
            List<Integer> backwardOrigin = List.of(group.toStopIdx, group.toRouteIdx);
            forwardGroups.computeIfAbsent(forwardOrigin, _ -> new ArrayList<>()).add(group);
            backwardGroups.computeIfAbsent(backwardOrigin, _ -> new ArrayList<>()).add(group);
        }
        List<List<Integer>> forwardOrigins = new ArrayList<>(forwardGroups.keySet());
        List<List<Integer>> backwardOrigins = new ArrayList<>(backwardGroups.keySet());
        forwardOrigins.sort(Builder::compareKeys);
        backwardOrigins.sort(Builder::compareKeys);

        // the slots: of the arrivals of each origin, and of the walks from them to the stops their groups end at
        List<Integer> slotStops = new ArrayList<>();
        List<Group[]> governing = new ArrayList<>();
        List<int[]> walkStops = new ArrayList<>();
        List<int[]> walkSlotIndices = new ArrayList<>();
        int[][] arrivalSlots = {filled(numberOfRouteStops), filled(numberOfRouteStops)};
        Group[][][] routeStopGroups = {new Group[numberOfRouteStops][], new Group[numberOfRouteStops][]};
        Map<Integer, List<Integer>> forwardStopSlots = new TreeMap<>();
        Map<Integer, List<Integer>> backwardStopSlots = new TreeMap<>();
        // the slots of the search departing come first
        int forwardSlots = 0;

        for (int d = FORWARD; d <= BACKWARD; d++) {
            boolean forward = d == FORWARD;
            if (!forward) {
                forwardSlots = slotStops.size();
            }
            Map<List<Integer>, List<Group>> originGroups = forward ? forwardGroups : backwardGroups;
            Map<Integer, List<Integer>> stopSlots = forward ? forwardStopSlots : backwardStopSlots;
            for (List<Integer> origin : forward ? forwardOrigins : backwardOrigins) {
                int stopIdx = origin.get(0);
                int routeIdx = origin.get(1);
                List<Group> originGroupList = Objects.requireNonNull(originGroups.get(origin));

                // the route stops of the origin start its groups
                for (int offset = 0; offset < routeTraversal.numberOfStops(routeIdx); offset++) {
                    int routeStopIdx = routeTraversal.firstRouteStops()[routeIdx] + offset;
                    if (routeTraversal.routeStops()[routeStopIdx] == stopIdx) {
                        routeStopGroups[d][routeStopIdx] = originGroupList.toArray(NO_GROUPS);
                    }
                }
                if (originGroupList.stream().noneMatch(group -> group.restrictive)) {
                    continue;
                }

                // the arrival slot: the restrictive groups at the stop itself
                int arrivalSlot = numberOfStops + slotStops.size();
                slotStops.add(stopIdx);
                governing.add(originGroupList.stream()
                        .filter(group -> group.restrictive && group.isAtOneStop())
                        .toArray(Group[]::new));
                stopSlots.computeIfAbsent(stopIdx, _ -> new ArrayList<>()).add(arrivalSlot);

                // the walk slots, at the other stops of the restrictive groups
                TreeMap<Integer, List<Group>> byOtherStop = new TreeMap<>();
                for (Group group : originGroupList) {
                    if (group.restrictive && !group.isAtOneStop()) {
                        byOtherStop.computeIfAbsent(forward ? group.toStopIdx : group.fromStopIdx,
                                _ -> new ArrayList<>()).add(group);
                    }
                }
                int[] targets = new int[byOtherStop.size()];
                int[] targetSlots = new int[byOtherStop.size()];
                walkStops.add(targets);
                walkSlotIndices.add(targetSlots);
                int i = 0;
                for (Map.Entry<Integer, List<Group>> entry : byOtherStop.entrySet()) {
                    int walkSlot = numberOfStops + slotStops.size();
                    slotStops.add(entry.getKey());
                    governing.add(entry.getValue().toArray(Group[]::new));
                    walkStops.add(null);
                    walkSlotIndices.add(null);
                    stopSlots.computeIfAbsent(entry.getKey(), _ -> new ArrayList<>()).add(walkSlot);
                    targets[i] = entry.getKey();
                    targetSlots[i++] = walkSlot;
                }

                // the arrivals at the route stops of the origin go to the slot
                for (int offset = 0; offset < routeTraversal.numberOfStops(routeIdx); offset++) {
                    int routeStopIdx = routeTraversal.firstRouteStops()[routeIdx] + offset;
                    if (routeTraversal.routeStops()[routeStopIdx] == stopIdx) {
                        arrivalSlots[d][routeStopIdx] = arrivalSlot;
                    }
                }
            }
        }

        int[][][] stopSlots = {new int[numberOfStops][], new int[numberOfStops][]};
        forwardStopSlots.forEach((stopIdx, slots) -> stopSlots[FORWARD][stopIdx] = slots.stream()
                .mapToInt(Integer::intValue)
                .toArray());
        backwardStopSlots.forEach((stopIdx, slots) -> stopSlots[BACKWARD][stopIdx] = slots.stream()
                .mapToInt(Integer::intValue)
                .toArray());

        boolean[][] routesWithTransfers = {new boolean[numberOfRoutes], new boolean[numberOfRoutes]};
        BitSet[] routeStopsWithTransfers = {new BitSet(numberOfRouteStops), new BitSet(numberOfRouteStops)};
        for (int d = FORWARD; d <= BACKWARD; d++) {
            for (int routeIdx = 0; routeIdx < numberOfRoutes; routeIdx++) {
                for (int offset = 0; offset < routeTraversal.numberOfStops(routeIdx); offset++) {
                    int routeStopIdx = routeTraversal.firstRouteStops()[routeIdx] + offset;
                    int stopIdx = routeTraversal.routeStops()[routeStopIdx];
                    if (routeStopGroups[d][routeStopIdx] != null || stopSlots[d][stopIdx] != null) {
                        routesWithTransfers[d][routeIdx] = true;
                        routeStopsWithTransfers[d].set(routeStopIdx);
                    }
                }
            }
        }

        // per slot of an arrival, where each walk of its stop lands: the walk slots of the stops its groups end at
        int[][] walkTargets = new int[slotStops.size()][];
        int[][] walksToOwnSlots = new int[slotStops.size()][];
        for (int slot = 0; slot < slotStops.size(); slot++) {
            int[] targetStops = walkStops.get(slot);
            if (targetStops == null || targetStops.length == 0) {
                continue;
            }
            TimeType timeType = slot < forwardSlots ? TimeType.DEPARTURE : TimeType.ARRIVAL;
            Stop stop = stopContext.stops()[slotStops.get(slot)];
            Transfer[] walks = stopContext.transfers(timeType);
            int[] targets = new int[stop.numberOfTransfers(timeType)];
            List<Integer> toOwnSlots = new ArrayList<>();
            for (int walk = 0; walk < targets.length; walk++) {
                int targetStopIdx = walks[stop.transferIdx(timeType) + walk].targetStopIdx();
                int i = Arrays.binarySearch(targetStops, targetStopIdx);
                targets[walk] = i < 0 ? targetStopIdx : walkSlotIndices.get(slot)[i];
                if (i >= 0) {
                    toOwnSlots.add(walk);
                }
            }
            walkTargets[slot] = targets;
            walksToOwnSlots[slot] = toOwnSlots.stream().mapToInt(Integer::intValue).toArray();
        }

        // per slot, the groups by the route they end at (routing backward: start from), each one route at the stop
        int[][] governedRoutes = new int[governing.size()][];
        Group[][] governingGroups = new Group[governing.size()][];
        for (int slot = 0; slot < governing.size(); slot++) {
            boolean forward = slot < forwardSlots;
            ToIntFunction<Group> governedRoute = forward ? group -> group.toRouteIdx : group -> group.fromRouteIdx;
            Group[] slotGroups = governing.get(slot);
            Arrays.sort(slotGroups, Comparator.comparingInt(governedRoute));
            governingGroups[slot] = slotGroups;
            governedRoutes[slot] = Arrays.stream(slotGroups).mapToInt(governedRoute).toArray();
        }


        return new TripTransfers(numberOfStops, orderedGroups, slotStops.stream().mapToInt(Integer::intValue).toArray(),
                governedRoutes, governingGroups, walkTargets, walksToOwnSlots, arrivalSlots, routeStopGroups, stopSlots,
                routesWithTransfers, routeStopsWithTransfers, routesNamingTrips);
    }

    /**
     * The number of groups, each with an {@link Group#index} below it.
     */
    int numberOfGroups() {
        return numberOfGroups;
    }

    /**
     * The number of slots, which follow the stops.
     */
    int numberOfSlots() {
        return slotStops.length;
    }

    /**
     * The stop of a stop or slot index.
     */
    int stopOf(int index) {
        return index < numberOfStops ? index : slotStops[index - numberOfStops];
    }

    /**
     * Whether any stop of a route has slots or starts groups, for the search in a direction.
     */
    boolean hasTransfers(TimeType timeType, int routeIdx) {
        return routesWithTransfers[direction(timeType)][routeIdx];
    }

    /**
     * Whether a trip transfer names a trip of a route it starts from (routing backward: ends at), which then changes
     * unlike the other trips of the route: else the trips of the route lead as far one as another.
     */
    boolean namesTrips(TimeType timeType, int routeIdx) {
        return routesNamingTrips[direction(timeType)][routeIdx];
    }

    /**
     * Whether the stop of a route stop has slots, or the route stop starts groups, for the search in a direction.
     */
    boolean hasTransfersAt(TimeType timeType, int routeStopIdx) {
        return routeStopsWithTransfers[direction(timeType)].get(routeStopIdx);
    }

    /**
     * The index a trip of a route reaches a stop at: the slot of the route there, or the stop.
     *
     * @param routeStopIdx the index of the route stop.
     * @param stopIdx      the index of its stop.
     */
    int arrivalIndex(TimeType timeType, int routeStopIdx, int stopIdx) {
        int slot = arrivalSlots[direction(timeType)][routeStopIdx];
        return slot == NO_INDEX ? stopIdx : slot;
    }

    /**
     * The groups a route stop starts: those from the route at the stop, or routing backward, those to it.
     */
    Group @Nullable [] groups(TimeType timeType, int routeStopIdx) {
        Group[][] directionGroups = groups[direction(timeType)];
        return directionGroups == null ? null : directionGroups[routeStopIdx];
    }

    /**
     * The slots at a stop, or null if it has none.
     */
    int @Nullable [] slots(TimeType timeType, int stopIdx) {
        int[][] directionSlots = stopSlots[direction(timeType)];
        return directionSlots == null ? null : directionSlots[stopIdx];
    }

    /**
     * The group the arrival of a slot changes to a route along, or null if the transfers of its stop apply to all its
     * trips.
     */
    @Nullable Group governingGroup(int slot, int routeIdx) {
        int i = Arrays.binarySearch(governedRoutes[slot - numberOfStops], routeIdx);
        return i < 0 ? null : governingGroups[slot - numberOfStops][i];
    }

    /**
     * The index a walk from a stop or slot to a stop lands at: a slot of the arrival walked from at that stop, or the
     * stop.
     *
     * @param walk the offset of the walk among the walks of the stop walked from, in the direction of the search.
     */
    int walkTarget(int sourceIdx, int walk, int targetStopIdx) {
        if (sourceIdx < numberOfStops) {
            return targetStopIdx;
        }
        int[] targets = walkTargets[sourceIdx - numberOfStops];
        return targets == null ? targetStopIdx : targets[walk];
    }

    /**
     * The walks from a slot that land in slots of its own, by their offset among the walks of its stop.
     */
    int[] walksToOwnSlots(int slot) {
        int[] walks = walksToOwnSlots[slot - numberOfStops];
        return walks == null ? NO_SLOTS : walks;
    }

    /**
     * The trip transfers with the realtime routes of a realtime layer (see {@link RealtimeLayer}), whose realtime trips
     * change as the scheduled trips they run in place of, as if the router had been built with them: for each group of
     * a route with realtime routes, a group is derived with each realtime route of that route in its place. The rules
     * of the routes apply as they are, a rule naming a trip applies to the realtime trips of that trip, and a rule
     * naming two trips to them and their realtime trips on any service days, as to the trips. The groups of the router
     * are kept, with their routes numbered as in the layer, and all are assembled anew in the order of their stops and
     * routes, as the router assembles its groups.
     *
     * @param stopContext    the stops of the layer, without slots.
     * @param routeTraversal the routes of the layer.
     * @param realtimeRoutes the realtime routes.
     */
    TripTransfers withRealtimeRoutes(StopContext stopContext, RouteTraversal routeTraversal,
                                     RealtimeRoutes realtimeRoutes) {
        int[] routeIndices = realtimeRoutes.routeIndices();
        RealtimeTripIndex index = new RealtimeTripIndex(routeTraversal, realtimeRoutes);
        List<Group> groups = new ArrayList<>(orderedGroups.size());
        // the groups of a realtime route in place of a route split by the router gather the rules of its parts
        Map<List<Integer>, Group> derived = new HashMap<>();
        for (Group routerGroup : orderedGroups) {
            Group group = routerGroup.withRoutes(routeIndices[routerGroup.fromRouteIdx],
                    routeIndices[routerGroup.toRouteIdx]);
            groups.add(group);
            for (int fromRouteIdx : index.withRealtimeRoutes(group.fromRouteIdx)) {
                for (int toRouteIdx : index.withRealtimeRoutes(group.toRouteIdx)) {
                    if (fromRouteIdx == group.fromRouteIdx && toRouteIdx == group.toRouteIdx) {
                        continue;
                    }
                    Group derivedGroup = group.derive(fromRouteIdx, toRouteIdx, index);
                    if (derivedGroup != null) {
                        derived.merge(List.of(group.fromStopIdx, fromRouteIdx, group.toStopIdx, toRouteIdx),
                                derivedGroup, Group::merge);
                    }
                }
            }
        }

        for (Group group : derived.values()) {
            group.complete();
            setCalls(group, routeTraversal);
            group.restrictive = group.isRestrictive();
        }
        int numberOfRoutes = routeTraversal.routes().length;
        boolean[][] layerRoutesNamingTrips = {new boolean[numberOfRoutes], new boolean[numberOfRoutes]};
        for (int routeIdx = 0; routeIdx < routeIndices.length; routeIdx++) {
            layerRoutesNamingTrips[FORWARD][routeIndices[routeIdx]] = routesNamingTrips[FORWARD][routeIdx];
            layerRoutesNamingTrips[BACKWARD][routeIndices[routeIdx]] = routesNamingTrips[BACKWARD][routeIdx];
        }
        nameTrips(derived.values(), layerRoutesNamingTrips);
        // a derived group names a trip of a route of the router only where its group does, so the groups of the router
        // stay as they are
        assert namesTripsAsTheRouter(routeIndices, layerRoutesNamingTrips) : "derived groups name other trips";
        for (Group group : derived.values()) {
            group.findHowTripsDiffer(layerRoutesNamingTrips);
        }

        groups.addAll(derived.values());
        groups.sort(KEY_ORDER);
        for (int i = 0; i < groups.size(); i++) {
            groups.get(i).index = i;
        }
        log.debug("Derived {} groups of trip transfers for {} realtime routes", derived.size(),
                realtimeRoutes.numberOfRoutes());

        return assemble(groups, stopContext, routeTraversal, layerRoutesNamingTrips);
    }

    /**
     * Whether the routes of the router name trips in a realtime layer as they do in the router.
     */
    private boolean namesTripsAsTheRouter(int[] routeIndices, boolean[][] layerRoutesNamingTrips) {
        for (int routeIdx = 0; routeIdx < routeIndices.length; routeIdx++) {
            for (int d = FORWARD; d <= BACKWARD; d++) {
                if (layerRoutesNamingTrips[d][routeIndices[routeIdx]] != routesNamingTrips[d][routeIdx]) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * The trip transfers from the trips of one route at a stop to those of another route at a stop.
     * <p>
     * The rule of a pair of trips is a minimum time in seconds, or {@link #IN_SEAT}, {@link #NOT_POSSIBLE},
     * {@link #STOP_TIME} or {@link #DEFAULT}.
     */
    static final class Group {

        private static final long[] NO_PAIRS = new long[0];
        private static final int NO_RULE = Integer.MIN_VALUE;

        final int fromStopIdx;
        final int fromRouteIdx;
        final int toStopIdx;
        final int toRouteIdx;
        private final Map<Long, Integer> pairMap = new HashMap<>();
        private final Map<Integer, Integer> fromTripRules;
        private final Map<Integer, Integer> toTripRules;
        private final Map<Integer, Integer> fromTripAnyRules;
        private final Map<Integer, Integer> toTripAnyRules;
        // the number of the group among the groups of the router
        int index = NO_INDEX;
        // where the search boards the route the group ends at (routing backward: starts from): at each of its calls at
        // the stop, since a trip reached too late for one call may be reached in time for a later one; and whether the
        // call picks up passengers (sets them down), else only a trip continued in seat is boarded there
        int[] toOffsets = NO_OFFSETS;
        int[] fromOffsets = NO_OFFSETS;
        boolean[] toBoarding = NO_CALLS;
        boolean[] fromAlighting = NO_CALLS;
        // whether a rule of the group lets the rider stay on board, which needs no pickup or drop-off at the stops
        boolean inSeat;
        // whether a trip transfer of the group refuses a change, or takes longer than the stops, that the stops allow
        boolean restrictive;
        // the walk or same stop transfer time of the stops, respecting a refusal, and as if they did not refuse one
        int defaultTime = NOT_POSSIBLE;
        int stopTime = NOT_POSSIBLE;
        // by specificity: both trips, a trip with the other route, a trip with any route, both routes or one; the pairs
        // of trips sorted by the trip they start from, and by the one they end at
        private long[] pairs = NO_PAIRS;
        private int[] pairRules = new int[0];
        // the positions of the trips the trip transfers name, on the route the group starts from and the one it ends at
        private int[] fromPositions = NO_SLOTS;
        private int[] toPositions = NO_SLOTS;
        private int routeRule = NO_RULE;
        private int routeRuleSpecificity = Integer.MAX_VALUE;
        // whether the trips of the route the group starts from differ in what they lead to along it, and routing
        // backward those of the route it ends at, see leadsFurtherByTrip
        private boolean fromTripsDiffer;
        private boolean toTripsDiffer;
        // the pairs of trips in the order of the trip they end at: their indices among the pairs
        private int[] pairsByTo = NO_SLOTS;
        // the positions of the trips that a trip transfer naming them lets change where the trips none names may not,
        // or sooner, on the route the group starts from and the one it ends at, see leadsFurther
        private int[] furtherFromPositions = NO_SLOTS;
        private int[] furtherToPositions = NO_SLOTS;

        Group(int fromStopIdx, int fromRouteIdx, int toStopIdx, int toRouteIdx) {
            this(fromStopIdx, fromRouteIdx, toStopIdx, toRouteIdx, new HashMap<>(), new HashMap<>(), new HashMap<>(),
                    new HashMap<>());
        }

        private Group(int fromStopIdx, int fromRouteIdx, int toStopIdx, int toRouteIdx,
                      Map<Integer, Integer> fromTripRules, Map<Integer, Integer> toTripRules,
                      Map<Integer, Integer> fromTripAnyRules, Map<Integer, Integer> toTripAnyRules) {
            this.fromStopIdx = fromStopIdx;
            this.fromRouteIdx = fromRouteIdx;
            this.toStopIdx = toStopIdx;
            this.toRouteIdx = toRouteIdx;
            this.fromTripRules = fromTripRules;
            this.toTripRules = toTripRules;
            this.fromTripAnyRules = fromTripAnyRules;
            this.toTripAnyRules = toTripAnyRules;
        }

        private static long pair(int fromPosition, int toPosition) {
            return (long) fromPosition << 32 | (toPosition & 0xFFFFFFFFL);
        }

        /**
         * Gathers the rules of two groups derived for the same routes at the same stops, from groups of the router of
         * routes it splits, see {@link TripTransfers#withRealtimeRoutes}: their route rules are the same, their rules
         * naming trips name other trips.
         */
        private static Group merge(Group group, Group other) {
            assert group.routeRule == other.routeRule && group.routeRuleSpecificity == other.routeRuleSpecificity :
                    "the groups of the parts of a route have the same route rules";
            group.pairMap.putAll(other.pairMap);
            group.fromTripRules.putAll(other.fromTripRules);
            group.toTripRules.putAll(other.toTripRules);
            group.fromTripAnyRules.putAll(other.fromTripAnyRules);
            group.toTripAnyRules.putAll(other.toTripAnyRules);
            return group;
        }

        // the maps are mostly empty: then a look-up neither boxes nor hashes the position
        private static @Nullable Integer get(Map<Integer, Integer> rules, int position) {
            return rules.isEmpty() ? null : rules.get(position);
        }

        private static IntStream keys(Map<Integer, Integer> rules) {
            return rules.keySet().stream().mapToInt(Integer::intValue);
        }

        /**
         * Whether a trip transfer of the group applies to a trip: one of the routes, or one naming the trip or a trip
         * of the other route. A trip without changes as the stops allow.
         *
         * @param knownPosition the position of the trip on its route.
         * @param from          whether the trip is the one the group starts from, or the one it ends at.
         */
        boolean hasRules(int knownPosition, boolean from) {
            return routeRule != NO_RULE || hasTripRules(knownPosition, from);
        }

        /**
         * Whether a trip of the group may change to any trip of the other route: always if the trip transfers of the
         * routes, or else the stops, allow a change; otherwise only if a trip transfer names the trip or a trip of the
         * other route.
         *
         * @param knownPosition the position of the trip on its route.
         * @param from          whether the trip is the one the group starts from, or the one it ends at.
         */
        boolean mayChange(int knownPosition, boolean from) {
            int genericRule = switch (routeRule) {
                case NO_RULE -> defaultTime;
                case STOP_TIME -> stopTime;
                default -> routeRule;
            };
            return genericRule != NOT_POSSIBLE || hasTripRules(knownPosition, from);
        }

        /**
         * Whether a later trip of the route the group starts from may lead further along the group than an earlier one
         * (routing backward: an earlier trip of the route it ends at than a later one). Trips that no trip transfer
         * names change alike, so the earliest leads to all the others lead to; and a trip changed to leads further than
         * an earlier one of its route only if a trip transfer from that route names trips in turn.
         *
         * @param from whether the trips are those the group starts from, or those it ends at.
         */
        boolean leadsFurtherByTrip(boolean from) {
            return from ? fromTripsDiffer : toTripsDiffer;
        }

        /**
         * Whether a trip transfer of the group names a trip, which then changes unlike the trips none names.
         *
         * @param from whether the trip is one the group starts from, or one it ends at.
         */
        boolean namesTrip(int position, boolean from) {
            return Arrays.binarySearch(from ? fromPositions : toPositions, position) >= 0;
        }

        /**
         * Whether a trip transfer of the group names a trip without a trip of the other route, so that it applies to
         * all its changes along the group.
         *
         * @param from whether the trip is one the group starts from, or one it ends at.
         */
        boolean hasOwnRule(int position, boolean from) {
            if (from) {
                return get(fromTripRules, position) != null || get(fromTripAnyRules, position) != null;
            }
            return get(toTripRules, position) != null || get(toTripAnyRules, position) != null;
        }

        /**
         * Whether a trip transfer naming a trip lets it change where the trips none names may not, or sooner: every
         * other trip changes at most where those trips do, and no sooner.
         *
         * @param from whether the trip is one the group starts from, or one it ends at.
         */
        boolean leadsFurther(int position, boolean from) {
            return Arrays.binarySearch(from ? furtherFromPositions : furtherToPositions, position) >= 0;
        }

        /**
         * Whether any trip leads further than the trips no trip transfer names, see {@link #leadsFurther}.
         */
        boolean hasTripsLeadingFurther(boolean from) {
            return (from ? furtherFromPositions : furtherToPositions).length > 0;
        }

        /**
         * The number of pairs of trips that a trip transfer names both of.
         */
        int numberOfPairs() {
            return pairs.length;
        }

        /**
         * The number of the first pair of a trip among the pairs in the order of its side, see {@link #pairTrip}; the
         * pairs of the trip follow one another from there.
         *
         * @param from whether the trip is one the group starts from, or one it ends at.
         */
        int firstPair(int position, boolean from) {
            int low = 0;
            int high = pairs.length;
            while (low < high) {
                int middle = (low + high) >>> 1;
                if (pairTrip(middle, from) < position) {
                    low = middle + 1;
                } else {
                    high = middle;
                }
            }
            return low;
        }

        /**
         * The position of the trip of a pair on the side given: the trip the pair starts from, or the one it ends at.
         *
         * @param i    the number of the pair among the pairs in the order of that side.
         * @param from whether the side is the route the group starts from, or the one it ends at.
         */
        int pairTrip(int i, boolean from) {
            return from ? (int) (pairs[i] >>> 32) : (int) pairs[pairsByTo[i]];
        }

        /**
         * The position of the other trip of a pair, see {@link #pairTrip}.
         */
        int pairPartner(int i, boolean from) {
            return from ? (int) pairs[i] : (int) (pairs[pairsByTo[i]] >>> 32);
        }

        /**
         * Finds whether the trips of the routes of the group differ in what they lead to along it (see
         * {@link #leadsFurtherByTrip}), and which ones lead further, see {@link #findTripsLeadingFurther}.
         *
         * @param routesNamingTrips per direction, the routes with trips that a trip transfer from them names (routing
         *                          backward: to them).
         */
        private void findHowTripsDiffer(boolean[][] routesNamingTrips) {
            fromTripsDiffer = fromPositions.length > 0 && routesNamingTrips[FORWARD][toRouteIdx];
            toTripsDiffer = toPositions.length > 0 && routesNamingTrips[BACKWARD][fromRouteIdx];
            findTripsLeadingFurther();
        }

        /**
         * Finds the trips that a trip transfer naming them lets change where the trips none names may not, or sooner. A
         * trip none names changes to a trip of the other route by the trip transfers that do not name it; a trip named
         * in a pair leads further if the pair takes less time than those, and a trip with a trip transfer for all its
         * changes is taken to.
         */
        private void findTripsLeadingFurther() {
            IntStream.Builder further = IntStream.builder();
            IntStream.Builder furtherTo = IntStream.builder();
            for (int i = 0; i < pairs.length; i++) {
                int fromPosition = (int) (pairs[i] >>> 32);
                int toPosition = (int) pairs[i];
                long time = time(pairRules[i]);
                if (time < time(ruleNotNaming(toTripRules, toTripAnyRules, toPosition))) {
                    further.add(fromPosition);
                }
                if (time < time(ruleNotNaming(fromTripRules, fromTripAnyRules, fromPosition))) {
                    furtherTo.add(toPosition);
                }
            }
            furtherFromPositions = IntStream.concat(further.build(),
                    IntStream.concat(keys(fromTripRules), keys(fromTripAnyRules))).distinct().sorted().toArray();
            furtherToPositions = IntStream.concat(furtherTo.build(),
                    IntStream.concat(keys(toTripRules), keys(toTripAnyRules))).distinct().sorted().toArray();
        }

        /**
         * Gets the rule for a trip of one route and any trip of the other route that no trip transfer names.
         *
         * @param rules    the rules naming the trip with the other route.
         * @param anyRules the rules naming the trip with any route.
         */
        private int ruleNotNaming(Map<Integer, Integer> rules, Map<Integer, Integer> anyRules, int position) {
            Integer rule = get(rules, position);
            if (rule == null) {
                rule = get(anyRules, position);
            }
            if (rule != null) {
                return rule;
            }
            return routeRule == NO_RULE ? DEFAULT : routeRule;
        }

        /**
         * Gets the time of a rule to compare rules by: staying on board is the soonest, a change that is not possible
         * the latest.
         */
        private long time(int rule) {
            int time = switch (rule) {
                case STOP_TIME -> stopTime;
                case DEFAULT -> defaultTime;
                default -> rule;
            };
            if (time == IN_SEAT) {
                return -1;
            }
            return time == NOT_POSSIBLE ? Long.MAX_VALUE : time;
        }

        /**
         * Whether a trip transfer names the trip, or a trip of the other route.
         */
        private boolean hasTripRules(int knownPosition, boolean from) {
            if (from) {
                return Arrays.binarySearch(fromPositions,
                        knownPosition) >= 0 || !toTripRules.isEmpty() || !toTripAnyRules.isEmpty();
            }
            return Arrays.binarySearch(toPositions,
                    knownPosition) >= 0 || !fromTripRules.isEmpty() || !fromTripAnyRules.isEmpty();
        }

        boolean isAtOneStop() {
            return fromStopIdx == toStopIdx;
        }

        /**
         * Whether a rule refuses a change, or takes longer than the stops, that the stops allow.
         */
        private boolean restricts(int rule) {
            int time = rule == STOP_TIME ? stopTime : rule;
            if (rule == IN_SEAT || defaultTime == NOT_POSSIBLE) {
                return false;
            }
            return time == NOT_POSSIBLE || time > defaultTime;
        }

        private boolean isRestrictive() {
            if (routeRule != NO_RULE && restricts(routeRule)) {
                return true;
            }
            return Arrays.stream(pairRules).anyMatch(this::restricts) || Stream.of(fromTripRules, toTripRules,
                            fromTripAnyRules, toTripAnyRules)
                    .flatMap(rules -> rules.values().stream())
                    .anyMatch(this::restricts);
        }

        /**
         * Gets the rule of a pair of trips, by their positions on their routes: the most specific one that applies. The
         * rule of the two trips to stay on board applies only where the vehicle of the one continues as the other; at
         * other calls of their routes at the stop, the next rule does.
         *
         * @param continues whether a vehicle continues between the calls of the trips.
         */
        int rule(int fromPosition, int toPosition, boolean continues) {
            int i = Arrays.binarySearch(pairs, pair(fromPosition, toPosition));
            if (i >= 0 && (continues || pairRules[i] != IN_SEAT)) {
                return pairRules[i];
            }
            Integer rule = get(fromTripRules, fromPosition);
            if (rule == null) {
                rule = get(toTripRules, toPosition);
            }
            if (rule == null) {
                rule = get(fromTripAnyRules, fromPosition);
            }
            if (rule == null) {
                rule = get(toTripAnyRules, toPosition);
            }
            if (rule != null) {
                return rule;
            }
            return routeRule == NO_RULE ? DEFAULT : routeRule;
        }

        /**
         * This group with its routes numbered as in a realtime layer, see {@link TripTransfers#withRealtimeRoutes}: it
         * shares the rules and what is known of them.
         */
        private Group withRoutes(int layerFromRouteIdx, int layerToRouteIdx) {
            Group group = new Group(fromStopIdx, layerFromRouteIdx, toStopIdx, layerToRouteIdx, fromTripRules,
                    toTripRules, fromTripAnyRules, toTripAnyRules);
            group.toOffsets = toOffsets;
            group.fromOffsets = fromOffsets;
            group.toBoarding = toBoarding;
            group.fromAlighting = fromAlighting;
            group.inSeat = inSeat;
            group.restrictive = restrictive;
            group.defaultTime = defaultTime;
            group.stopTime = stopTime;
            group.pairs = pairs;
            group.pairRules = pairRules;
            group.fromPositions = fromPositions;
            group.toPositions = toPositions;
            group.routeRule = routeRule;
            group.routeRuleSpecificity = routeRuleSpecificity;
            group.fromTripsDiffer = fromTripsDiffer;
            group.toTripsDiffer = toTripsDiffer;
            group.pairsByTo = pairsByTo;
            group.furtherFromPositions = furtherFromPositions;
            group.furtherToPositions = furtherToPositions;
            return group;
        }

        /**
         * Derives the group of a realtime route in place of one route of the group or both, or null if no rule of it
         * applies there, see {@link TripTransfers#withRealtimeRoutes}. The stops and their times are those of this
         * group, whose routes are numbered as in the layer.
         *
         * @param fromRouteIdx the route the derived group starts from: that of this group, or a realtime route of its
         *                     route.
         * @param toRouteIdx   the route the derived group ends at.
         */
        private @Nullable Group derive(int fromRouteIdx, int toRouteIdx, RealtimeTripIndex index) {
            boolean fromRealtime = fromRouteIdx != this.fromRouteIdx;
            boolean toRealtime = toRouteIdx != this.toRouteIdx;
            Group derived = new Group(fromStopIdx, fromRouteIdx, toStopIdx, toRouteIdx);
            derived.routeRule = routeRule;
            derived.routeRuleSpecificity = routeRuleSpecificity;
            int fromRealtimeRouteIdx = fromRealtime ? fromRouteIdx : NO_INDEX;
            int toRealtimeRouteIdx = toRealtime ? toRouteIdx : NO_INDEX;
            copyTripRules(fromTripRules, derived.fromTripRules, this.fromRouteIdx, fromRealtimeRouteIdx, index);
            copyTripRules(fromTripAnyRules, derived.fromTripAnyRules, this.fromRouteIdx, fromRealtimeRouteIdx, index);
            copyTripRules(toTripRules, derived.toTripRules, this.toRouteIdx, toRealtimeRouteIdx, index);
            copyTripRules(toTripAnyRules, derived.toTripAnyRules, this.toRouteIdx, toRealtimeRouteIdx, index);

            // a pair of trips holds for their realtime trips as well, whatever their service days, as for the trips,
            // such as a feeder arriving after midnight and a trip of the next service day
            for (int i = 0; i < pairs.length; i++) {
                int fromPosition = (int) (pairs[i] >>> 32);
                int toPosition = (int) pairs[i];
                if (!fromRealtime) {
                    for (int toTrip : index.trips(toRouteIdx, this.toRouteIdx, toPosition)) {
                        derived.pairMap.put(pair(fromPosition, toTrip), pairRules[i]);
                    }
                    continue;
                }
                for (int fromTrip : index.trips(fromRouteIdx, this.fromRouteIdx, fromPosition)) {
                    if (!toRealtime) {
                        derived.pairMap.put(pair(fromTrip, toPosition), pairRules[i]);
                        continue;
                    }
                    for (int toTrip : index.trips(toRouteIdx, this.toRouteIdx, toPosition)) {
                        derived.pairMap.put(pair(fromTrip, toTrip), pairRules[i]);
                    }
                }
            }

            boolean hasTripRules = !derived.fromTripRules.isEmpty() || !derived.toTripRules.isEmpty();
            boolean hasTripAnyRules = !derived.fromTripAnyRules.isEmpty() || !derived.toTripAnyRules.isEmpty();
            if (routeRule == NO_RULE && derived.pairMap.isEmpty() && !hasTripRules && !hasTripAnyRules) {
                return null;
            }
            derived.stopTime = stopTime;
            derived.defaultTime = defaultTime;
            return derived;
        }

        /**
         * Copies the rules naming trips of a route of this group to a derived group: as they are, or to the realtime
         * trips of the trips they name on a realtime route.
         *
         * @param routeIdx         the route of this group.
         * @param realtimeRouteIdx the realtime route, or NO_INDEX for the route itself.
         */
        private static void copyTripRules(Map<Integer, Integer> rules, Map<Integer, Integer> derivedRules,
                                          int routeIdx, int realtimeRouteIdx, RealtimeTripIndex index) {
            if (realtimeRouteIdx == NO_INDEX) {
                derivedRules.putAll(rules);
                return;
            }
            rules.forEach((position, rule) -> {
                for (int trip : index.trips(realtimeRouteIdx, routeIdx, position)) {
                    derivedRules.put(trip, rule);
                }
            });
        }

        private void add(int specificity, int fromPosition, int toPosition, int rule) {
            switch (specificity) {
                case 1 -> pairMap.put(pair(fromPosition, toPosition), rule);
                case 2 -> {
                    if (fromPosition != NO_INDEX) {
                        fromTripRules.put(fromPosition, rule);
                    } else {
                        toTripRules.put(toPosition, rule);
                    }
                }
                case 3 -> {
                    if (fromPosition != NO_INDEX) {
                        fromTripAnyRules.put(fromPosition, rule);
                    } else {
                        toTripAnyRules.put(toPosition, rule);
                    }
                }
                default -> {
                    // both routes (4) rank above one route (5); of two equally specific ones, the later
                    if (specificity <= routeRuleSpecificity) {
                        routeRule = rule;
                        routeRuleSpecificity = specificity;
                    }
                }
            }
        }

        /**
         * Sorts the trip transfers of both trips for their look-up.
         */
        private void complete() {
            pairs = pairMap.keySet().stream().mapToLong(Long::longValue).sorted().toArray();
            pairRules = new int[pairs.length];
            for (int i = 0; i < pairs.length; i++) {
                pairRules[i] = Objects.requireNonNull(pairMap.get(pairs[i]));
            }
            pairMap.clear();
            inSeat = routeRule == IN_SEAT || Arrays.stream(pairRules).anyMatch(rule -> rule == IN_SEAT) || Stream.of(
                            fromTripRules, toTripRules, fromTripAnyRules, toTripAnyRules)
                    .anyMatch(rules -> rules.containsValue(IN_SEAT));
            fromPositions = IntStream.concat(Arrays.stream(pairs).mapToInt(pair -> (int) (pair >>> 32)),
                    IntStream.concat(keys(fromTripRules), keys(fromTripAnyRules))).distinct().sorted().toArray();
            toPositions = IntStream.concat(Arrays.stream(pairs).mapToInt(pair -> (int) pair),
                    IntStream.concat(keys(toTripRules), keys(toTripAnyRules))).distinct().sorted().toArray();
            pairsByTo = IntStream.range(0, pairs.length)
                    .boxed()
                    .sorted(Comparator.comparingLong(i -> pair((int) pairs[i], (int) (pairs[i] >>> 32))))
                    .mapToInt(Integer::intValue)
                    .toArray();
        }

    }

    /**
     * Looks up the realtime trips of a realtime layer by the scheduled trips they run in place of, which are known by
     * their route, numbered as in the layer, and their position on it.
     */
    private static final class RealtimeTripIndex {

        // the number of each realtime route, by its index among the routes of the layer
        private final Map<Integer, Integer> numbers = new HashMap<>();
        // per route of the router with realtime routes, by its index in the layer: the route, and the realtime routes
        // of the route it belongs to with all its parts
        private final Map<Integer, int[]> routes = new HashMap<>();
        // per realtime route: its trips by their scheduled trip
        private final List<Map<Long, int[]>> tripsByScheduledTrip = new ArrayList<>();

        private static long key(int routeIdx, int position) {
            return (long) routeIdx << 32 | (position & 0xFFFFFFFFL);
        }

        private RealtimeTripIndex(RouteTraversal routeTraversal, RealtimeRoutes realtimeRoutes) {
            Route[] layerRoutes = routeTraversal.routes();
            Map<String, List<Integer>> realtimeRoutesById = new HashMap<>();
            for (int route = 0; route < realtimeRoutes.numberOfRoutes(); route++) {
                int routeIdx = realtimeRoutes.routes()[route];
                numbers.put(routeIdx, route);
                int[] scheduledRoutes = realtimeRoutes.scheduledRoutes()[route];
                int[] positions = realtimeRoutes.scheduledPositions()[route];
                realtimeRoutesById.computeIfAbsent(layerRoutes[scheduledRoutes[0]].id(), _ -> new ArrayList<>())
                        .add(routeIdx);

                Map<Long, List<Integer>> byScheduledTrip = new HashMap<>();
                for (int trip = 0; trip < positions.length; trip++) {
                    long scheduledTrip = key(scheduledRoutes[trip], positions[trip]);
                    byScheduledTrip.computeIfAbsent(scheduledTrip, _ -> new ArrayList<>(1)).add(trip);
                }
                Map<Long, int[]> trips = HashMap.newHashMap(byScheduledTrip.size());
                byScheduledTrip.forEach((scheduledTrip, list) -> trips.put(scheduledTrip,
                        list.stream().mapToInt(Integer::intValue).toArray()));
                tripsByScheduledTrip.add(trips);
            }

            for (int routeIdx = 0; routeIdx < layerRoutes.length; routeIdx++) {
                List<Integer> realtime = routeTraversal.realtimeRoutes()[routeIdx] ? null : realtimeRoutesById.get(
                        layerRoutes[routeIdx].id());
                if (realtime != null) {
                    int[] withRealtime = new int[realtime.size() + 1];
                    withRealtime[0] = routeIdx;
                    for (int i = 0; i < realtime.size(); i++) {
                        withRealtime[i + 1] = realtime.get(i);
                    }
                    routes.put(routeIdx, withRealtime);
                }
            }
        }

        /**
         * A route of the router, numbered as in the layer, and the realtime routes of its route, the route first.
         */
        int[] withRealtimeRoutes(int routeIdx) {
            int[] withRealtime = routes.get(routeIdx);
            return withRealtime == null ? new int[]{routeIdx} : withRealtime;
        }

        /**
         * The trips of a realtime route that run a scheduled trip in its place.
         *
         * @param realtimeRouteIdx  the realtime route.
         * @param scheduledRouteIdx the route of the scheduled trip.
         * @param position          the position of the scheduled trip on that route.
         */
        int[] trips(int realtimeRouteIdx, int scheduledRouteIdx, int position) {
            int[] trips = tripsByScheduledTrip.get(number(realtimeRouteIdx)).get(key(scheduledRouteIdx, position));
            return trips == null ? NO_SLOTS : trips;
        }

        private int number(int realtimeRouteIdx) {
            return Objects.requireNonNull(numbers.get(realtimeRouteIdx));
        }
    }

    /**
     * Compiles the trip transfers of a router.
     */
    static final class Builder {

        private final Lookup lookup;
        private final StopContext stopContext;
        private final RouteTraversal routeTraversal;
        private final Set<Integer> refusingStops;
        private final Map<Long, Integer> refusedWalks;
        private final Map<String, int[]> trips = new HashMap<>();
        // the groups by their stops and routes: from stop, from route, to stop and to route, in that order
        private final TreeMap<List<Integer>, Group> groups = new TreeMap<>(Builder::compareKeys);

        /**
         * @param refusingStops the stops that refuse transfers.
         * @param refusedWalks  the walks between stops that refuse transfers, by their source and target stop, with the
         *                      time they would take.
         */
        Builder(Lookup lookup, StopContext stopContext, RouteTraversal routeTraversal, Set<Integer> refusingStops,
                Map<Long, Integer> refusedWalks) {
            this.lookup = lookup;
            this.stopContext = stopContext;
            this.routeTraversal = routeTraversal;
            this.refusingStops = refusingStops;
            this.refusedWalks = refusedWalks;
            Route[] routes = routeTraversal.routes();
            for (int routeIdx = 0; routeIdx < routes.length; routeIdx++) {
                String[] tripIds = routes[routeIdx].tripIds();
                for (int position = 0; position < tripIds.length; position++) {
                    trips.put(tripIds[position], new int[]{routeIdx, position});
                }
            }
        }

        private static int compareKeys(List<Integer> key, List<Integer> otherKey) {
            for (int i = 0; i < key.size(); i++) {
                int comparison = Integer.compare(key.get(i), otherKey.get(i));
                if (comparison != 0) {
                    return comparison;
                }
            }
            return 0;
        }

        static long walk(int sourceStopIdx, int targetStopIdx) {
            return (long) sourceStopIdx << 32 | (targetStopIdx & 0xFFFFFFFFL);
        }

        private static int encode(TripTransfer transfer) {
            return switch (transfer.type()) {
                case MINIMUM_TIME -> transfer.duration();
                case STOP_TIME -> STOP_TIME;
                case IN_SEAT -> IN_SEAT;
                case NOT_POSSIBLE -> NOT_POSSIBLE;
            };
        }

        void add(TripTransfer transfer) {
            int fromStopIdx = Objects.requireNonNull(lookup.stops().get(transfer.fromStopId()));
            int toStopIdx = Objects.requireNonNull(lookup.stops().get(transfer.toStopId()));
            List<int[]> from = resolve(transfer.fromRouteId(), transfer.fromTripId(), fromStopIdx);
            List<int[]> to = resolve(transfer.toRouteId(), transfer.toTripId(), toStopIdx);
            boolean fromTrip = transfer.fromTripId() != null;
            boolean toTrip = transfer.toTripId() != null;
            boolean fromRoute = fromTrip || transfer.fromRouteId() != null;
            boolean toRoute = toTrip || transfer.toRouteId() != null;
            int specificity;
            if (fromTrip && toTrip) {
                specificity = 1;
            } else if ((fromTrip && toRoute) || (toTrip && fromRoute)) {
                specificity = 2;
            } else if (fromTrip || toTrip) {
                specificity = 3;
            } else if (fromRoute && toRoute) {
                specificity = 4;
            } else {
                specificity = 5;
            }

            int rule = encode(transfer);
            for (int[] fromTrips : from) {
                for (int[] toTrips : to) {
                    group(fromStopIdx, fromTrips[0], toStopIdx, toTrips[0]).add(specificity, fromTrips[1], toTrips[1],
                            rule);
                }
            }
        }

        /**
         * Resolves a side of a trip transfer to routes, each with the position of the trip on it, or NO_INDEX: the
         * route of the trip, the routes of the route, or every route at the stop.
         *
         * @throws IllegalArgumentException if the router does not have the route or the trip, or the trip is of another
         *                                  route.
         */
        private List<int[]> resolve(@Nullable String routeId, @Nullable String tripId, int stopIdx) {
            if (tripId != null) {
                int[] trip = trips.get(tripId);
                if (trip == null) {
                    throw new IllegalArgumentException("Trip " + tripId + " does not exist");
                }
                if (routeId != null && !routeTraversal.routes()[trip[0]].id().equals(routeId)) {
                    throw new IllegalArgumentException("Trip " + tripId + " does not belong to route " + routeId);
                }
                return List.of(trip);
            }

            List<int[]> routes = new ArrayList<>();
            if (routeId != null) {
                int[] routeIndices = lookup.routes().get(routeId);
                if (routeIndices == null) {
                    throw new IllegalArgumentException("Route " + routeId + " does not exist");
                }
                for (int routeIdx : routeIndices) {
                    routes.add(new int[]{routeIdx, NO_INDEX});
                }
            } else {
                Stop stop = stopContext.stops()[stopIdx];
                for (int i = stop.stopRouteIdx(); i < stop.stopRouteIdx() + stop.numberOfRoutes(); i++) {
                    routes.add(new int[]{stopContext.stopRoutes()[i], NO_INDEX});
                }
            }
            return routes;
        }

        private Group group(int fromStopIdx, int fromRouteIdx, int toStopIdx, int toRouteIdx) {
            return groups.computeIfAbsent(List.of(fromStopIdx, fromRouteIdx, toStopIdx, toRouteIdx),
                    _ -> new Group(fromStopIdx, fromRouteIdx, toStopIdx, toRouteIdx));
        }

        /**
         * Finds the walk between two stops, or NOT_POSSIBLE.
         */
        private int findWalk(int sourceStopIdx, int targetStopIdx) {
            Stop stop = stopContext.stops()[sourceStopIdx];
            Transfer[] transfers = stopContext.transfers();
            for (int i = stop.transferIdx(); i >= 0 && i < stop.transferIdx() + stop.numberOfTransfers(); i++) {
                if (transfers[i].targetStopIdx() == targetStopIdx) {
                    return transfers[i].duration();
                }
            }
            return NOT_POSSIBLE;
        }

        TripTransfers build() {
            int numberOfRoutes = routeTraversal.routes().length;
            if (groups.isEmpty()) {
                return none(stopContext.stops().length, routeTraversal.routeStops().length, numberOfRoutes);
            }

            int numberOfGroups = 0;
            for (Group group : groups.values()) {
                group.index = numberOfGroups++;
                group.complete();
                setCalls(group, routeTraversal);
                if (group.isAtOneStop()) {
                    int sameStopTime = stopContext.stops()[group.fromStopIdx].sameStopTransferTime();
                    group.stopTime = sameStopTime;
                    group.defaultTime = refusingStops.contains(group.fromStopIdx) ? NOT_POSSIBLE : sameStopTime;
                } else {
                    group.defaultTime = findWalk(group.fromStopIdx, group.toStopIdx);
                    Integer refused = refusedWalks.get(walk(group.fromStopIdx, group.toStopIdx));
                    group.stopTime = refused == null ? group.defaultTime : refused;
                }
                group.restrictive = group.isRestrictive();
            }

            // the routes with trips that a trip transfer from them names, and routing backward to them
            boolean[][] routesNamingTrips = {new boolean[numberOfRoutes], new boolean[numberOfRoutes]};
            nameTrips(groups.values(), routesNamingTrips);
            for (Group group : groups.values()) {
                group.findHowTripsDiffer(routesNamingTrips);
            }

            TripTransfers tripTransfers = assemble(List.copyOf(groups.values()), stopContext, routeTraversal,
                    routesNamingTrips);
            log.info("Compiled {} groups of trip transfers from {} and to {} routes at stops, into {} slots",
                    groups.size(), countOrigins(true), countOrigins(false), tripTransfers.numberOfSlots());

            return tripTransfers;
        }

        /**
         * Counts the origins of the groups: departing the routes at the stops the groups start at, arriving those at
         * the stops they end at.
         */
        private long countOrigins(boolean forward) {
            return groups.keySet()
                    .stream()
                    .map(key -> forward ? key.subList(0, 2) : key.subList(2, 4))
                    .distinct()
                    .count();
        }
    }
}
