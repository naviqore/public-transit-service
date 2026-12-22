package org.naviqore.raptor.router;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.naviqore.raptor.QueryConfig;
import org.naviqore.raptor.TimeType;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.naviqore.raptor.router.QueryState.INFINITY;

/**
 * Scans routes, which are passing marked stops, for each round.
 */
@Slf4j
class RouteScanner {

    private static final int SECONDS_IN_DAY = 86400;
    private static final int NO_LIMIT = -1;
    private static final int NO_TRIP_FOUND = -1;
    private static final int NOT_POSSIBLE = -1;
    private static final int NOT_READ = Integer.MIN_VALUE;

    /**
     * The number of trips a route runs on a day from which the trip to take at a stop is found by binary search, not by
     * reading the trips one after the other: on the Swiss feed, reading them is faster up to 63 trips, a binary search
     * from 64 on.
     */
    private static final int BINARY_SEARCH_MIN_TRIPS = 64;

    private final Stop[] stops;
    private final int[] stopRoutes;
    private final int[] firstRouteStops;
    private final int[] routeStops;
    private final boolean[] boardingAllowed;
    private final boolean[] alightingAllowed;
    private final TripTransfers tripTransfers;
    private final QueryState queryState;

    private final int minTransferDuration;
    private final int maxWalkDuration;
    private final TimeType timeType;
    private final boolean forward;
    private final int timeDirection;

    // the stop times of the days to scan, from the first day (startDayOffset) on, forward or backward in time
    private final DayStopTimes[] days;
    private final int startDayOffset;

    private final BitSet routesToScanMask;

    // the furthest trip time of each route on the days to scan, read from the days when the route is first scanned
    private final int[] furthestTripTimes;
    // of a query of several passes: the trips the groups of trip transfers allow changing to, by the index of the group
    private final KnownTargets @Nullable [] knownTargets;
    // whether the query runs several passes, whose labels are kept for the next, see boardsAtStop
    private final boolean severalPasses;
    // the boardings along trip transfers made in the pass: made again, one would only repeat its work in a later round
    private final Set<BoardingKey> madeBoardings = new HashSet<>();
    // on a route with trip transfers, the trips ridden besides the active trip, which is the earliest: later trips
    // that may change to trips the active trip may not, see covers
    private final List<ActiveTrip> otherTrips = new ArrayList<>();
    // the boardings found along a group of trip transfers at a call, see addPendingBoarding
    private final List<FoundBoarding> foundBoardings = new ArrayList<>();
    // how long after the start of a journey its first trip may leave at the latest, see setFirstTripLimit
    private int firstTripLimit = NO_LIMIT;
    // the time beyond which a label is of no use, see setTimeLimit
    private int timeLimit;
    // the boardings found along trip transfers, by route: those to board in the round scanned, and in the next
    private @Nullable Map<Integer, List<PendingBoarding>> pendingBoardings;
    private @Nullable Map<Integer, List<PendingBoarding>> nextPendingBoardings;

    /**
     * @param queryState        the query state with the best time per stop and label per stop and round.
     * @param raptorData        the current raptor data structures.
     * @param queryConfig       the query config.
     * @param timeType          the time type (arrival or departure).
     * @param referenceDateTime the reference date time for the query in the time zone of the timetable, whose date the
     *                          days to scan are around.
     * @param maxDaysToScan     the maximum number of days to scan, from the first source time.
     * @param sourceTimeSpan    the time in seconds between the first source time and the last one, shifted by the time
     *                          window of a range query.
     * @param severalPasses     whether the query runs several passes, which find the same trip transfers again.
     */
    RouteScanner(QueryState queryState, RaptorData raptorData, QueryConfig queryConfig, TimeType timeType,
                 ZonedDateTime referenceDateTime, int maxDaysToScan, int sourceTimeSpan, boolean severalPasses) {
        // constant data structures
        this.stops = raptorData.getStopContext().stops();
        this.stopRoutes = raptorData.getStopContext().stopRoutes();
        this.firstRouteStops = raptorData.getRouteTraversal().firstRouteStops();
        this.routeStops = raptorData.getRouteTraversal().routeStops();
        this.boardingAllowed = raptorData.getRouteTraversal().boardingAllowed();
        this.alightingAllowed = raptorData.getRouteTraversal().alightingAllowed();
        this.tripTransfers = raptorData.getTripTransfers();

        // note: will also change outside of scanner, due to footpath relaxation
        this.queryState = queryState;

        // constant configuration of scanner
        this.minTransferDuration = queryConfig.getMinimumTransferDuration();
        this.maxWalkDuration = queryConfig.getMaximumWalkDuration();
        int numberOfRoutes = raptorData.getRouteTraversal().routes().length;
        this.routesToScanMask = new BitSet(numberOfRoutes);
        this.timeType = timeType;
        this.forward = timeType == TimeType.DEPARTURE;
        this.timeDirection = forward ? 1 : -1;

        if (maxDaysToScan < 1) {
            throw new IllegalArgumentException("maxDaysToScan must be greater than 0.");
        }

        // the source times differ, and a time window shifts them by up to its length: the days they reach are scanned
        // too, later ones departing, earlier ones arriving, by their date in the time zone, since a night with a change
        // of time is an hour shorter or longer
        LocalDate referenceDate = referenceDateTime.toLocalDate();
        ZonedDateTime windowEnd = referenceDateTime.plusSeconds((long) timeDirection * sourceTimeSpan);
        int windowDays = (int) Math.abs(ChronoUnit.DAYS.between(referenceDate, windowEnd.toLocalDate()));
        int actualDaysToScan;
        if (maxDaysToScan == 1) {
            // single-day scan
            actualDaysToScan = 1;
            startDayOffset = 0;

        } else {
            // multi-day scan: the day before the reference day (after it, arriving) is scanned too if one of its trips
            // runs at the reference time or after it (before it, arriving): a trip after midnight of the day before, or
            // a trip of the day after before midnight, as GTFS counts the times of the day daylight saving time starts
            // from 23:00 of the day before
            LocalDate adjacentDay = forward ? referenceDate.minusDays(1) : referenceDate.plusDays(1);
            int referenceTime = DateTimeConverter.toUtcSeconds(referenceDateTime.toOffsetDateTime(), adjacentDay);
            if (reachesReferenceTime(raptorData, queryConfig, forward, adjacentDay, referenceTime)) {
                startDayOffset = -1;
                actualDaysToScan = maxDaysToScan;
            } else {
                startDayOffset = 0;
                actualDaysToScan = maxDaysToScan - 1;
            }
        }

        days = new DayStopTimes[actualDaysToScan + windowDays];
        for (int i = 0; i < days.length; i++) {
            int dayOffset = i + startDayOffset;
            LocalDate date = forward ? referenceDate.plusDays(dayOffset) : referenceDate.minusDays(dayOffset);
            days[i] = raptorData.getStopTimeProvider().getStopTimesForDate(date, queryConfig);
        }

        furthestTripTimes = new int[numberOfRoutes];
        Arrays.fill(furthestTripTimes, NOT_READ);
        timeLimit = forward ? INFINITY : -INFINITY;
        knownTargets = severalPasses ? new KnownTargets[tripTransfers.numberOfGroups()] : null;
        this.severalPasses = severalPasses;
    }

    /**
     * Whether a trip of the day before the reference day (after it, arriving) runs at the reference time or after it
     * (before it, arriving). Arriving, the stop times of the day after are not even read, which would build them if
     * they are not cached, while none of its trips can run yet: its service day begins twelve hours before its noon,
     * before midnight only on the day daylight saving time starts.
     */
    private static boolean reachesReferenceTime(RaptorData raptorData, QueryConfig queryConfig, boolean forward,
                                                LocalDate adjacentDay, int referenceTime) {
        StopTimeProvider stopTimeProvider = raptorData.getStopTimeProvider();
        if (!forward && referenceTime < stopTimeProvider.earliestTime(adjacentDay)) {
            return false;
        }
        DayStopTimes adjacentStopTimes = stopTimeProvider.getStopTimesForDate(adjacentDay, queryConfig);
        int furthestTime = forward ? adjacentStopTimes.latest() : adjacentStopTimes.earliest();
        boolean reaches = forward ? furthestTime >= referenceTime : furthestTime <= referenceTime;
        return furthestTime != RaptorTripMaskProvider.RouteTripMask.NO_TRIP && reaches;
    }

    /**
     * Whether a label starts a journey: the initial label of a source stop, or a walk from one.
     */
    private static boolean isStartOfJourney(QueryState.Label label) {
        if (label.type() == QueryState.LabelType.TRANSFER) {
            QueryState.Label previous = label.previous();
            return previous != null && previous.type() == QueryState.LabelType.INITIAL;
        }
        return label.type() == QueryState.LabelType.INITIAL;
    }

    private static QueryState.Label routeLabel(ActiveTrip activeTrip, int targetTime, int routeIdx, int stopIdx) {
        return new QueryState.Label(activeTrip.entryTime, targetTime, QueryState.LabelType.ROUTE, routeIdx,
                activeTrip.tripOffset, stopIdx, activeTrip.previousLabel);
    }

    /**
     * Whether the vehicle of a known trip continues as another trip that a trip transfer links it to, as GTFS links
     * trips: as the trip of the same service day, or as that of the next service day if it leaves earlier in the day
     * than the vehicle arrives. The trip of another day is another vehicle, however soon it leaves, so the next rule
     * applies to it, see {@link #rule}. Leaving earlier in the day is told by leaving less than 12 hours after the
     * vehicle arrives: GTFS has a linked trip leave close to the arrival, and a trip of the next day leaving about a
     * day later is another vehicle, also when a realtime update has the vehicle arrive later than that trip leaves, as
     * when the trip of its own day is canceled.
     *
     * @param time      the time the known trip reaches (routing backward: leaves) its stop.
     * @param tripTime  the time the other trip leaves (routing backward: reaches) its stop.
     * @param daysApart the days to scan from the day of the known trip to the day of the other trip, in the direction
     *                  of the search.
     */
    private static boolean isSameVehicle(int time, int tripTime, int daysApart) {
        return daysApart == 0 || (daysApart == 1 && Math.abs(tripTime - time) < SECONDS_IN_DAY / 2);
    }

    /**
     * Limits how long after the start of a journey, a source stop at its source time or a stop walked to from it, its
     * first trip may leave (routing backward: how long before the end its last trip may arrive). A pass of a range
     * query takes only trips leaving in the time window, the rest of which this is. Each start of a journey at a stop
     * has a limit of its own, and an arrival that starts no journey has none, see {@link QueryState}.
     *
     * @param duration the limit in seconds, inclusive, or -1 for none.
     */
    void setFirstTripLimit(int duration) {
        firstTripLimit = duration;
    }

    /**
     * Sets the time beyond which the scan sets no label and boards no trip: later than it, or routing backward earlier.
     * A label beyond the best time at the target or the cut-off time of the query is removed when its round ends, and
     * every label that follows from it is beyond that time too: a trip boarded after it, a walk from it, and a trip
     * transfer from an arrival beyond it.
     *
     * @param timeLimit the time limit, or infinity (routing backward: minus infinity) for none.
     */
    void setTimeLimit(int timeLimit) {
        this.timeLimit = timeLimit;
    }

    /**
     * Whether a time is beyond the time limit, see {@link #setTimeLimit}.
     */
    private boolean isBeyondTimeLimit(int time) {
        return forward ? time > timeLimit : time < timeLimit;
    }

    /**
     * Scans all routes passing marked stops for the given round.
     *
     * @param round the current round.
     */
    void scan(int round) {
        pendingBoardings = nextPendingBoardings;
        nextPendingBoardings = null;
        if (pendingBoardings != null) {
            pendingBoardings.values()
                    .forEach(boardings -> boardings.forEach(boarding -> madeBoardings.add(boarding.key())));
        }
        setRoutesToScanMask();
        log.debug("Scanning routes for round {}", round);

        // scan selected routes and mark stops with improved times
        for (int currentRouteIdx = routesToScanMask.nextSetBit(
                0); currentRouteIdx >= 0; currentRouteIdx = routesToScanMask.nextSetBit(currentRouteIdx + 1)) {
            scanRoute(currentRouteIdx, round);
        }
    }

    /**
     * Sets the routes to scan from the marked stops: the routes at them that run on a day to scan, see
     * {@link DayStopTimes}.
     */
    private void setRoutesToScanMask() {
        routesToScanMask.clear();
        for (int stopIdx = queryState.nextStopMarkedThisRound(
                0); stopIdx >= 0; stopIdx = queryState.nextStopMarkedThisRound(stopIdx + 1)) {
            for (DayStopTimes day : days) {
                int[] stopRoutesOfDay = day.stopRoutes();
                int stopRouteEndIdx = day.stopRouteIdx()[stopIdx + 1];
                for (int stopRouteIdx = day.stopRouteIdx()[stopIdx]; stopRouteIdx < stopRouteEndIdx; stopRouteIdx++) {
                    routesToScanMask.set(stopRoutesOfDay[stopRouteIdx]);
                }
            }
        }

        // the routes boarded along trip transfers
        if (pendingBoardings != null) {
            pendingBoardings.keySet().forEach(routesToScanMask::set);
        }
    }

    /**
     * Whether boardings found along trip transfers wait for the next round, which a search has to run then, even if it
     * marked no stop.
     */
    boolean hasPendingBoardings() {
        return nextPendingBoardings != null && !nextPendingBoardings.isEmpty();
    }

    /**
     * Starts a pass of a query: the boardings found along trip transfers in a pass before are dropped, and those made
     * in it are forgotten, since a pass routes from other times.
     */
    void startPass() {
        madeBoardings.clear();
        pendingBoardings = null;
        nextPendingBoardings = null;
    }

    /**
     * Scan a route in time type applicable direction to find the best times for each stop on route for given round.
     *
     * @param currentRouteIdx the index of the current route.
     * @param round           the current round.
     */
    private void scanRoute(int currentRouteIdx, int round) {
        // without a trip on the days to scan, the route has no furthest trip time
        int furthestTripTime = getFurthestTripTimeOfRoute(currentRouteIdx);
        if (furthestTripTime == (forward ? -INFINITY : INFINITY)) {
            return;
        }

        int lastRound = round - 1;
        ActiveTrip activeTrip = null;

        int firstRouteStopIdx = firstRouteStops[currentRouteIdx];
        int numberOfStops = firstRouteStops[currentRouteIdx + 1] - firstRouteStopIdx;

        int startOffset = forward ? 0 : numberOfStops - 1;
        int endOffset = forward ? numberOfStops : -1;

        // the stops with trip transfers are scanned by scanStopWithTransfers, the others as follows
        List<PendingBoarding> pending = pendingBoardings == null ? null : pendingBoardings.get(currentRouteIdx);
        boolean withTransfers = pending != null || tripTransfers.hasTransfers(timeType, currentRouteIdx);
        otherTrips.clear();

        for (int stopOffset = startOffset; stopOffset != endOffset; stopOffset += timeDirection) {
            int routeStopIdx = firstRouteStopIdx + stopOffset;
            int stopIdx = routeStops[routeStopIdx];

            if (withTransfers && hasTransfersAt(routeStopIdx, stopOffset, pending)) {
                activeTrip = scanStopWithTransfers(activeTrip, routeStopIdx, stopOffset, currentRouteIdx, numberOfStops,
                        round, pending);
                continue;
            }

            Stop stop = stops[stopIdx];
            int bestStopTime = queryState.getComparableBestTime(stopIdx);

            // find first marked stop in route
            if (activeTrip == null) {
                if (!canEnterAtStop(bestStopTime, stopIdx, stopOffset, furthestTripTime, numberOfStops)) {
                    continue;
                }
            } else if (canArrive(routeStopIdx)) {
                // in this case we are on a trip and need to check if time has improved
                int stopTimeIndex = activeTrip.firstStopTimeIdx + 2 * stopOffset;
                // the stopTimeIndex points to the arrival time of the stop and stopTimeIndex + 1 to the departure time
                int targetTime = activeTrip.stopTimes[forward ? stopTimeIndex : stopTimeIndex + 1];
                targetTime += activeTrip.dayTimeOffset;

                if (!checkIfTripIsPossibleAndUpdateMarks(targetTime, activeTrip, bestStopTime, stopIdx, round,
                        lastRound, currentRouteIdx) && !(withTransfers && boardsBesides(activeTrip, stopIdx, stopOffset,
                        lastRound))) {
                    continue;
                }
            } else if (!canEnterAtStop(bestStopTime, stopIdx, stopOffset, furthestTripTime, numberOfStops)) {
                // the trip does not set down passengers at the stop (pick them up, routing backward), but a label of
                // the round before may still catch an earlier trip there
                continue;
            }

            if (!canBoard(routeStopIdx)) {
                continue;
            }

            ActiveTrip possibleTrip = findPossibleTrip(stopIdx, stop, stopOffset, currentRouteIdx, numberOfStops,
                    lastRound);
            if (withTransfers) {
                activeTrip = board(activeTrip, possibleTrip, stopOffset);
                activeTrip = boardAfterStarts(activeTrip, stopIdx, stop, stopOffset, currentRouteIdx, numberOfStops,
                        lastRound);
            } else if (activeTrip == null || (possibleTrip != null && !isBetter(getTripTime(activeTrip, stopOffset),
                    possibleTrip.entryTime()))) {
                // a trip boarded here replaces the active trip unless it is worse: the stop's label may be in time for
                // an earlier (later, routing backward) trip than the active one, or only for a worse one, or for none,
                // once the transfer time is added
                activeTrip = possibleTrip;
            }
        }
    }

    /**
     * Whether a trip may be boarded at a stop after its label of the round before, which is no earlier (later, routing
     * backward) than the active trip there: if the active trip and the other trips ridden that may change to every
     * later trip reach the stop later still, or there are none, see {@link #covers}.
     */
    private boolean boardsBesides(ActiveTrip activeTrip, int stopIdx, int stopOffset, int lastRound) {
        if (coversAll(activeTrip) || !queryState.isMarkedThisRound(stopIdx)) {
            return false;
        }
        QueryState.Label label = queryState.getLabel(lastRound, stopIdx);
        ActiveTrip coveringTrip = tripCoveringAll(activeTrip);
        return label != null && (coveringTrip == null || isBetter(label.targetTime(),
                getArrivalTime(coveringTrip, stopOffset)));
    }

    /**
     * Boards a trip at a stop of a route with trip transfers: it replaces the active trip unless it is worse, as in
     * {@link #scanRoute}, and either trip is ridden on besides it unless the other covers it.
     *
     * @return the active trip, the earliest (latest, routing backward) ridden.
     */
    private @Nullable ActiveTrip board(@Nullable ActiveTrip activeTrip, @Nullable ActiveTrip trip, int stopOffset) {
        if (trip == null) {
            return activeTrip;
        }
        if (activeTrip == null) {
            return trip;
        }
        // of trips leaving at the same time, the one before the other on the route is no later at the stops after
        int activeTime = getTripTime(activeTrip, stopOffset);
        boolean later = isBetter(activeTime, trip.entryTime()) || (activeTime == trip.entryTime() && isAfter(trip,
                activeTrip, stopOffset));
        boolean covered = later && covers(activeTrip, trip, stopOffset);
        for (ActiveTrip other : otherTrips) {
            covered |= later && covers(other, trip, stopOffset);
        }
        if (covered) {
            return activeTrip;
        }

        if (!otherTrips.isEmpty()) {
            otherTrips.removeIf(other -> covers(trip, other, stopOffset));
        }
        if (later) {
            otherTrips.add(trip);
            return activeTrip;
        }
        if (!covers(trip, activeTrip, stopOffset)) {
            otherTrips.add(activeTrip);
        }
        return trip;
    }

    /**
     * Whether a trip ridden on a route covers another at a stop: everything the other leads to from there, the first
     * leads to as well, no later (earlier, routing backward). It does if it is no later and may change to every trip
     * the other may change to: the other itself and the later trips of the route, see {@link #addPendingBoardings}. A
     * trip boarded at a stop may change to every later trip (see {@link #coversAll}), one boarded along a trip transfer
     * to those the transfer allows: so it covers only a trip boarded at the same stop along the same group of trip
     * transfers, from the same trip by the same rules, reaching the stop no later (leaving it no earlier, routing
     * backward).
     */
    private boolean covers(ActiveTrip trip, ActiveTrip other, int stopOffset) {
        if (isAfter(trip, other, stopOffset)) {
            return false;
        }
        BoardingByRule byRule = trip.byRule;
        if (byRule == null) {
            return !isLimited(trip) || coversWithinLimit(trip, other);
        }
        BoardingByRule otherByRule = other.byRule;
        boolean sameStop = trip.entryOffset == other.entryOffset;
        return otherByRule != null && sameStop && byRule.changesLike(otherByRule) && !isBetter(otherByRule.knownTime(),
                byRule.knownTime());
    }

    /**
     * Whether the first trip of a journey of a range query, which changes only to the later trips leaving within a
     * limit where it was boarded, covers another trip: a first trip too, boarded where it was or later on the route
     * (earlier, routing backward), with a limit no later (earlier, routing backward).
     */
    private boolean coversWithinLimit(ActiveTrip trip, ActiveTrip other) {
        boolean boardedBefore = timeDirection * trip.entryOffset <= timeDirection * other.entryOffset;
        return other.byRule == null && isLimited(other) && boardedBefore && !isBetter(trip.previousLabel.targetTime(),
                other.previousLabel.targetTime());
    }

    /**
     * Whether a trip ridden on a route may change to every later trip of it, see {@link #addPendingBoardings}.
     */
    private boolean coversAll(ActiveTrip trip) {
        return trip.byRule == null && !isLimited(trip);
    }

    /**
     * The earliest (latest, routing backward) trip ridden that may change to every later trip, or null.
     */
    private @Nullable ActiveTrip tripCoveringAll(@Nullable ActiveTrip activeTrip) {
        if (activeTrip == null || coversAll(activeTrip)) {
            return activeTrip;
        }
        for (ActiveTrip other : otherTrips) {
            if (coversAll(other)) {
                return other;
            }
        }
        return null;
    }

    /**
     * Whether the first trip of a journey may only lead to later trips leaving within a limit, see
     * {@link #setFirstTripLimit}.
     */
    private boolean isLimited(ActiveTrip trip) {
        return firstTripLimit != NO_LIMIT && isStartOfJourney(trip.previousLabel);
    }

    /**
     * Whether a trip of a route is after another (before it, routing backward): on the same day by their order, which
     * the trips keep at every stop, else by their times at the stop.
     */
    private boolean isAfter(ActiveTrip trip, ActiveTrip other, int stopOffset) {
        if (trip.dayIndex == other.dayIndex) {
            return timeDirection * trip.firstStopTimeIdx > timeDirection * other.firstStopTimeIdx;
        }
        return isBetter(getTripTime(other, stopOffset), getTripTime(trip, stopOffset));
    }

    /**
     * Whether a stop of a route takes part in trip transfers for the search (see {@link TripTransfers}): the arrivals
     * of the route there go to a slot and start groups, the stop has slots to board after, or a boarding found along a
     * trip transfer is at it.
     */
    private boolean hasTransfersAt(int routeStopIdx, int stopOffset, @Nullable List<PendingBoarding> pending) {
        if (tripTransfers.hasTransfersAt(timeType, routeStopIdx)) {
            return true;
        }
        if (pending != null) {
            for (PendingBoarding boarding : pending) {
                if (boarding.stopOffset() == stopOffset) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Scans a stop of a route that takes part in trip transfers: the active trip reaches it at the slot of the route
     * there, if the route has one, and starts the groups of the route there; and a trip is boarded after the arrival at
     * the stop and those in its slots, unless the trip in a slot changes to this route by a rule (see
     * {@link #changesByRule}), as {@link #scanRoute} boards after the arrival at a stop, or at a boarding found along a
     * trip transfer.
     *
     * @return the trip to ride on from the stop.
     */
    private @Nullable ActiveTrip scanStopWithTransfers(@Nullable ActiveTrip activeTrip, int routeStopIdx,
                                                       int stopOffset, int routeIdx, int numberOfStops, int round,
                                                       @Nullable List<PendingBoarding> pending) {
        int stopIdx = routeStops[routeStopIdx];
        if (activeTrip != null) {
            // a trip that sets down no one at the stop (picks up no one, routing backward) reaches it only to stay on
            // board, see addPendingBoarding: it records no arrival to change from
            boolean arrives = canArrive(routeStopIdx);
            int arrivalIdx = tripTransfers.arrivalIndex(timeType, routeStopIdx, stopIdx);
            TripTransfers.Group @Nullable [] groups = tripTransfers.groups(timeType, routeStopIdx);
            int activeTime = getArrivalTime(activeTrip, stopOffset);
            if (!isBeyondTimeLimit(activeTime)) {
                boolean boardsAfterArrival = arrives && updateArrival(activeTime, activeTrip, arrivalIdx, round,
                        routeIdx);
                if (groups != null) {
                    addPendingBoardings(groups, activeTrip, activeTime, stopOffset, arrivalIdx, routeIdx,
                            boardsAfterArrival);
                }
            }
            // the other trips reach the stop later than the active trip: only their trip transfers can do more
            otherTrips.removeIf(other -> isBeyondTimeLimit(getArrivalTime(other, stopOffset)));
            if (groups != null) {
                for (ActiveTrip other : otherTrips) {
                    addPendingBoardings(groups, other, getArrivalTime(other, stopOffset), stopOffset, arrivalIdx,
                            routeIdx, false);
                }
            }
        }

        boolean endOfRoute = forward ? stopOffset == numberOfStops - 1 : stopOffset == 0;
        if (endOfRoute) {
            return activeTrip;
        }
        if (!canBoard(routeStopIdx)) {
            // only a trip the rider stays on board of is boarded where it picks up no one (sets down no one)
            return boardPending(activeTrip, pending, stopOffset);
        }

        // a label no earlier (later, routing backward) than a trip ridden that covers all reaches nothing it does not
        Stop stop = stops[stopIdx];
        ActiveTrip coveringTrip = tripCoveringAll(activeTrip);
        int coveredTime = coveringTrip == null ? 0 : getArrivalTime(coveringTrip, stopOffset);
        ActiveTrip possibleTrip = boardAfter(stopIdx, stop, stopOffset, routeIdx, numberOfStops, round - 1,
                coveringTrip != null, coveredTime);
        int[] slots = tripTransfers.slots(timeType, stopIdx);
        if (slots != null) {
            for (int slot : slots) {
                // few slots were reached in the round before
                if (queryState.isMarkedThisRound(slot) && !changesByRule(slot, routeIdx, round - 1)) {
                    possibleTrip = better(possibleTrip,
                            boardAfter(slot, stop, stopOffset, routeIdx, numberOfStops, round - 1, coveringTrip != null,
                                    coveredTime));
                }
            }
        }

        ActiveTrip boarded = boardAfterStarts(board(activeTrip, possibleTrip, stopOffset), stopIdx, stop, stopOffset,
                routeIdx, numberOfStops, round - 1);
        return boardPending(boarded, pending, stopOffset);
    }

    /**
     * Boards the trips of a route with trip transfers after every label that starts a journey at a stop, under a limit
     * of the first trip (see {@link #findPossibleTripAfter}): a later trip, which a later start is in time for, may
     * change to trips the earliest may not, so both are ridden unless one covers the other, see {@link #board}.
     *
     * @return the active trip, the earliest (latest, routing backward) ridden.
     */
    private @Nullable ActiveTrip boardAfterStarts(@Nullable ActiveTrip activeTrip, int stopIdx, Stop stop,
                                                  int stopOffset, int routeIdx, int numberOfStops, int lastRound) {
        // a journey starts before the first round only, and the trips of a route change alike unless a trip transfer
        // names one of them
        if (firstTripLimit == NO_LIMIT || lastRound != 0 || !tripTransfers.namesTrips(timeType,
                routeIdx) || !queryState.isMarkedThisRound(stopIdx)) {
            return activeTrip;
        }
        QueryState.Label label = queryState.getLabel(lastRound, stopIdx);
        List<QueryState.Label> startLabels = queryState.getStartLabels(stopIdx);
        if (label == null || !isStartOfJourney(label) || startLabels.size() < 2) {
            return activeTrip;
        }

        for (QueryState.Label startLabel : startLabels) {
            activeTrip = board(activeTrip, findPossibleTrip(startLabel, stop, stopOffset, routeIdx, numberOfStops),
                    stopOffset);
        }
        return activeTrip;
    }

    /**
     * Boards the trips found along trip transfers at a stop of the route.
     *
     * @return the trip to ride on from the stop.
     */
    private @Nullable ActiveTrip boardPending(@Nullable ActiveTrip activeTrip, @Nullable List<PendingBoarding> pending,
                                              int stopOffset) {
        if (pending != null) {
            for (PendingBoarding boarding : pending) {
                if (boarding.stopOffset() == stopOffset) {
                    activeTrip = board(activeTrip, boarding.trip(), stopOffset);
                }
            }
        }
        return activeTrip;
    }

    /**
     * Records the arrival of the active trip at a stop or slot, as {@link #checkIfTripIsPossibleAndUpdateMarks} does.
     *
     * @return whether the next round boards after the arrival, which it does if the arrival improved the stop or slot.
     */
    private boolean updateArrival(int targetTime, ActiveTrip activeTrip, int idx, int round, int routeIdx) {
        QueryState.Label label = new QueryState.Label(activeTrip.entryTime, targetTime, QueryState.LabelType.ROUTE,
                routeIdx, activeTrip.tripOffset, idx, activeTrip.previousLabel);
        if (!stops[idx].refusesTransfers() && isBetter(targetTime, queryState.getComparableBestTime(idx))) {
            queryState.setBestTime(idx, targetTime);
            queryState.setLabel(round, idx, label);
            queryState.setTripLabel(idx, label);
            queryState.mark(idx);
            return true;
        }
        boolean boardsAfterStarts = boardsAfterStarts(idx, targetTime);
        if (boardsAfterStarts) {
            queryState.setLabel(round, idx, label);
            queryState.mark(idx);
        }
        if (isBetter(targetTime, queryState.getBestTripTime(idx))) {
            queryState.setTripLabel(idx, label);
        }
        return boardsAfterStarts;
    }

    /**
     * Whether the next round boards after an arrival on a trip that is no improvement at its stop: under a limit of the
     * first trip, if only starts of journeys beat it there, see {@link QueryState#isBestAfterStarts}.
     */
    private boolean boardsAfterStarts(int idx, int targetTime) {
        // an arrival on a trip as early has been asked before
        return firstTripLimit != NO_LIMIT && isBetter(targetTime,
                queryState.getBestTripTime(idx)) && !stops[idx].refusesTransfers() && queryState.isBestAfterStarts(idx,
                targetTime);
    }

    /**
     * Whether the trip that reached a slot, on it or before walking to it, changes to a route by the rules of a group
     * of trip transfers, so that the slot does not board the route as its stop would.
     */
    private boolean changesByRule(int slot, int routeIdx, int lastRound) {
        TripTransfers.Group group = tripTransfers.governingGroup(slot, routeIdx);
        if (group == null) {
            return false;
        }
        QueryState.Label label = queryState.getLabel(lastRound, slot);
        QueryState.Label tripLabel = label == null || label.type() == QueryState.LabelType.ROUTE ? label : label.previous();
        return tripLabel == null || group.hasRules(tripLabel.tripOffset(), forward);
    }

    /**
     * Finds the trip to board at a stop after the label of the round before at the stop or one of its slots, if that
     * round improved it: with a trip ridden that covers all only if the label is earlier (later, routing backward) than
     * that trip at the stop, since only then it can catch a trip that trip does not cover, as
     * {@link #checkIfTripIsPossibleAndUpdateMarks} tells; and without one, as {@link #canEnterAtStop} tells.
     *
     * @param covered     whether a trip ridden covers all, see {@link #tripCoveringAll}.
     * @param coveredTime the time that trip reaches the stop at.
     */
    private @Nullable ActiveTrip boardAfter(int labelIdx, Stop stop, int stopOffset, int routeIdx, int numberOfStops,
                                            int lastRound, boolean covered, int coveredTime) {
        if (!queryState.isMarkedThisRound(labelIdx)) {
            return null;
        }
        QueryState.Label label = queryState.getLabel(lastRound, labelIdx);
        if (label == null) {
            return null;
        }
        if (covered ? !isBetter(label.targetTime(), coveredTime) : isBetter(getFurthestTripTimeOfRoute(routeIdx),
                queryState.getComparableBestTime(labelIdx))) {
            return null;
        }
        return findPossibleTripAfter(label, stop, stopOffset, routeIdx, numberOfStops);
    }

    /**
     * Of two trips to board at a stop, the better one, or the first of equally good ones.
     */
    private @Nullable ActiveTrip better(@Nullable ActiveTrip trip, @Nullable ActiveTrip otherTrip) {
        if (trip == null) {
            return otherTrip;
        }
        if (otherTrip == null) {
            return trip;
        }
        return isBetter(otherTrip.entryTime(), trip.entryTime()) ? otherTrip : trip;
    }

    /**
     * Finds the boardings along the groups of trip transfers a route stop starts, for the next round: for each group
     * and each call of the route it ends at (routing backward: starts from) at its stop, the best trip of that route a
     * trip of this route allows changing to there, since a trip reached too late at one call may be reached in time at
     * another. The trips of this route are those that can be boarded where the active trip was, the active trip and
     * those after it (before it, routing backward) on every day to scan: one trip may refuse a change that a later one
     * allows, also one of another service day. A trip boarded along a trip transfer is the first that transfer allows,
     * so a later trip counts only if the transfer allows it too. Where the trips may lead further one than another (see
     * {@link TripTransfers.Group#leadsFurtherByTrip}), the boarding of every trip counts that no earlier one covers
     * (see {@link #coversChangesOf}), since the trip may change to trips the earlier ones may not: once a trip no trip
     * transfer names is boarded, only a trip that reaches the stop before it, as one of another day may, or that a trip
     * transfer lets change further or sooner than those. Else only the best boarding counts, of trips leaving at the
     * same time the one before the other on its route, and the trips of a day are read until one reaches the stop after
     * its trip leaves.
     * <p>
     * A trip no rule of a group applies to changes as the stops allow: from the stop, or from its slot if the next
     * round boards after its arrival there (see {@link #changesByRule}), and every trip if the group is not
     * restrictive. Then only a trip with rules can do better, and only one that reaches the stop before the active trip
     * has changed.
     *
     * @param boardsAfterArrival whether the next round boards after the arrival of the active trip.
     */
    private void addPendingBoardings(TripTransfers.Group[] groups, ActiveTrip activeTrip, int activeTime,
                                     int stopOffset, int arrivalIdx, int routeIdx, boolean boardsAfterArrival) {
        for (TripTransfers.Group group : groups) {
            int[] targetOffsets = forward ? group.toOffsets : group.fromOffsets;
            for (int call = 0; call < targetOffsets.length; call++) {
                addPendingBoarding(group, call, targetOffsets[call], activeTrip, activeTime, stopOffset, arrivalIdx,
                        routeIdx, boardsAfterArrival);
            }
        }
    }

    /**
     * Finds the boarding along a group of trip transfers at a call of the route it ends at (routing backward: starts
     * from), see {@link #addPendingBoardings}.
     *
     * @param call         the number of the call among the calls of the route at the stop of the group.
     * @param targetOffset the position of the call on the route.
     */
    private void addPendingBoarding(TripTransfers.Group group, int call, int targetOffset, ActiveTrip activeTrip,
                                    int activeTime, int stopOffset, int arrivalIdx, int routeIdx,
                                    boolean boardsAfterArrival) {
        // where the trip sets down no one (picks up no one, routing backward), or the call of the other route picks up
        // no one (sets down no one), the rider can only stay on board, which no change by the stops is
        boolean arrives = canArrive(firstRouteStops[routeIdx] + stopOffset);
        boolean inSeat = !arrives || !(forward ? group.toBoarding : group.fromAlighting)[call];
        boolean continues = continuesAt(group, stopOffset, targetOffset);
        if (inSeat && !(group.inSeat && continues)) {
            return;
        }
        int tripStopTimes = 2 * (firstRouteStops[routeIdx + 1] - firstRouteStops[routeIdx]);
        int activeTripNumber = (activeTrip.firstStopTimeIdx - days[activeTrip.dayIndex].routeStopTimes()[routeIdx]) / tripStopTimes;
        boolean limited = firstTripLimit != NO_LIMIT && isStartOfJourney(activeTrip.previousLabel);
        int limitTime = limited ? activeTrip.previousLabel.targetTime() + timeDirection * firstTripLimit : 0;

        boolean activeHasRules = group.hasRules(activeTrip.tripOffset, forward);
        boolean changesByStops = !inSeat && (!group.restrictive || (boardsAfterArrival && !activeHasRules));
        int stopTransferTime = changesByStops ? transferTime(group, TripTransfers.DEFAULT) : NOT_POSSIBLE;
        int changedByStops = activeTime + timeDirection * stopTransferTime;

        foundBoardings.clear();
        boolean readsEveryTrip = group.leadsFurtherByTrip(forward);
        boolean tripsLeadFurther = readsEveryTrip && group.hasTripsLeadingFurther(forward);
        int bestEntryTime = forward ? INFINITY : -INFINITY;
        // when the first trip boarded that no trip transfer names reaches the stop (routing backward: the last, when
        // it leaves): it covers the trips that reach the stop no earlier, but those leading further. The trips of
        // another day are not in the order of their times, so they are told by that time, and where a vehicle
        // continues, as the trip of its own service day, a trip covers those of its day only
        int unnamedTime = forward ? INFINITY : -INFINITY;
        for (int dayIndex = 0; dayIndex < days.length; dayIndex++) {
            DayStopTimes day = days[dayIndex];
            int numberOfTrips = day.numberOfTrips(routeIdx);
            if (numberOfTrips == 0) {
                continue;
            }
            if (group.inSeat) {
                unnamedTime = forward ? INFINITY : -INFINITY;
            }

            int[] stopTimes = day.stopTimes();
            int routeStopTimes = day.routeStopTimes()[routeIdx];
            int timeOffset = timeDirection * (dayIndex + startDayOffset) * SECONDS_IN_DAY;
            // the times the trips of the day are boarded at where the active trip was
            int entryTimeIdx = routeStopTimes + 2 * activeTrip.entryOffset + (forward ? 1 : 0);
            int firstTrip;
            if (dayIndex == activeTrip.dayIndex) {
                firstTrip = activeTripNumber;
            } else {
                // another day can do better only if its first trip (routing backward: its last) reaches the stop
                // in time, and if one of its trips is boarded after the active trip (before it, routing backward)
                int dayTime = stopTimes[routeStopTimes + (forward ? 0 : numberOfTrips - 1) * tripStopTimes + 2 * stopOffset + (forward ? 0 : 1)] + timeOffset;
                int furthestTime = (forward ? day.routeLatest()[routeIdx] : day.routeEarliest()[routeIdx]) + timeOffset;
                boolean afterBest = !readsEveryTrip && isBetter(bestEntryTime, dayTime);
                boolean afterUnnamed = !tripsLeadFurther && !isBetter(dayTime, unnamedTime);
                if (afterBest || afterUnnamed || isBeyondTimeLimit(
                        dayTime) || (stopTransferTime != NOT_POSSIBLE && !isBetter(dayTime,
                        changedByStops)) || isBetter(furthestTime, activeTrip.entryTime)) {
                    continue;
                }
                firstTrip = findFirstPossibleTrip(stopTimes, entryTimeIdx, tripStopTimes, numberOfTrips,
                        activeTrip.entryTime - timeOffset);
            }

            for (int trip = firstTrip; trip >= 0 && trip < numberOfTrips; trip += timeDirection) {
                // when the trip reaches the stop, and when it is boarded where the active trip was
                int time = stopTimes[routeStopTimes + trip * tripStopTimes + 2 * stopOffset + (forward ? 0 : 1)] + timeOffset;
                if ((!readsEveryTrip && isBetter(bestEntryTime, time)) || isBeyondTimeLimit(time)) {
                    break;
                }
                boolean afterUnnamed = !isBetter(time, unnamedTime);
                if (afterUnnamed && !tripsLeadFurther) {
                    break;
                }
                if (stopTransferTime != NOT_POSSIBLE && !isBetter(time, changedByStops)) {
                    break;
                }
                int entryTime = stopTimes[entryTimeIdx + trip * tripStopTimes] + timeOffset;
                if (limited && isBetter(limitTime, entryTime)) {
                    break;
                }

                int position = day.tripPosition(routeIdx, trip);
                if (afterUnnamed && !group.leadsFurther(position, forward)) {
                    continue;
                }
                boolean active = dayIndex == activeTrip.dayIndex && trip == activeTripNumber;
                boolean hasRules = active ? activeHasRules : group.hasRules(position, forward);
                if (changesByStops && !hasRules) {
                    continue;
                }
                if (!group.mayChange(position, forward)) {
                    continue;
                }
                TransferTarget target = inSeat ? findTripTransferTarget(group, targetOffset, position, time, dayIndex,
                        continues, true) : findTripTransferTarget(group, call, targetOffset, stopOffset, position, time,
                        dayIndex, trip, continues);
                if (target == null || isBeyondTimeLimit(target.entryTime())) {
                    continue;
                }
                // of trips leaving at the same time, the one before the other on the route is no later at the stops
                // after
                boolean better = isBetter(target.entryTime(),
                        bestEntryTime) || (!readsEveryTrip && target.entryTime() == bestEntryTime && isBefore(target,
                        foundBoardings.getFirst().target()));
                if (readsEveryTrip ? isCovered(group, position, time, dayIndex, continues, inSeat) : !better) {
                    continue;
                }
                // whether a later trip can be boarded where the active trip was is asked of the few that count: it
                // looks up the rule the active trip was boarded by
                if (!active && !isBoardedLikeActiveTrip(activeTrip, position, entryTime, dayIndex)) {
                    continue;
                }
                if (!readsEveryTrip) {
                    foundBoardings.clear();
                }
                foundBoardings.add(new FoundBoarding(target, position, time, entryTime, dayIndex));
                if (better) {
                    bestEntryTime = target.entryTime();
                }
                if (readsEveryTrip && isBetter(time, unnamedTime) && !group.namesTrip(position, forward)) {
                    unnamedTime = time;
                }
            }
        }

        for (FoundBoarding found : foundBoardings) {
            addPendingBoarding(group, call, targetOffset, activeTrip, arrivalIdx, routeIdx, continues, inSeat, found);
        }
    }

    /**
     * Whether a trip to change to is before another of its route and day (after it, routing backward), by their order,
     * which the trips keep at every stop.
     */
    private boolean isBefore(TransferTarget target, TransferTarget other) {
        return target.dayIndex() == other.dayIndex() && timeDirection * target.firstStopTimeIdx() < timeDirection * other.firstStopTimeIdx();
    }

    /**
     * Whether a boarding found along a group of trip transfers covers that of a trip of the route, see
     * {@link #coversChangesOf}.
     */
    private boolean isCovered(TripTransfers.Group group, int position, int time, int dayIndex, boolean continues,
                              boolean inSeat) {
        for (FoundBoarding found : foundBoardings) {
            if (coversChangesOf(group, found, position, time, dayIndex, continues, inSeat)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the trip of a boarding found along a group of trip transfers changes to every trip that a later trip of
     * its route (earlier, routing backward) changes to, so that the boarding of that trip adds nothing: it reaches the
     * stop earlier, and no trip transfer takes it longer by more than that, or lets only the other trip change. The two
     * trips change alike but for the trip transfers that name one of them with a trip of the other route, which are
     * compared pair by pair; a trip with a trip transfer for all its changes is not compared, nor are trips of
     * different days, on which a vehicle continues as other trips. Where a vehicle continues, it does so as the trips
     * of one service day alone (see {@link #isSameVehicle}), so the trips change alike by the next rules too, by which
     * they change to the trips of the other days.
     *
     * @param position the position of the other trip on the route.
     * @param time     the time the other trip reaches (routing backward: leaves) the stop of the group.
     * @param dayIndex the index of the day of the other trip among the days to scan.
     * @param inSeat   whether only a rule to stay on board allows a change.
     */
    private boolean coversChangesOf(TripTransfers.Group group, FoundBoarding found, int position, int time,
                                    int dayIndex, boolean continues, boolean inSeat) {
        if (found.dayIndex() != dayIndex || group.hasOwnRule(found.position(), forward) || group.hasOwnRule(position,
                forward)) {
            return false;
        }
        int timeAhead = timeDirection * (time - found.time());
        if (!changesAsPairsOf(group, found, position, timeAhead, continues, inSeat)) {
            return false;
        }
        return !continues || !group.inSeat || changesAsPairsOf(group, found, position, timeAhead, false, inSeat);
    }

    /**
     * Whether the trip of a boarding found changes to each trip that a trip transfer names with it or with another trip
     * of its route, as the other trip does, see {@link #coversChangesOf}.
     *
     * @param position  the position of the other trip on the route.
     * @param timeAhead the time the trip of the boarding reaches the stop ahead of the other trip.
     */
    private boolean changesAsPairsOf(TripTransfers.Group group, FoundBoarding found, int position, int timeAhead,
                                     boolean continues, boolean inSeat) {
        return changesAsPairsOf(group, position, found.position(), position, timeAhead, continues,
                inSeat) && changesAsPairsOf(group, found.position(), found.position(), position, timeAhead, continues,
                inSeat);
    }

    /**
     * Whether a trip changes to each trip that a trip transfer names with a given trip of its route, if another trip of
     * the route does, see {@link #coversChangesOf}.
     *
     * @param pairedPosition the position of the trip whose pairs are compared.
     * @param position       the position of the trip that is to change wherever the other does.
     * @param otherPosition  the position of the other trip.
     * @param timeAhead      the time the trip reaches the stop ahead of the other trip.
     */
    private boolean changesAsPairsOf(TripTransfers.Group group, int pairedPosition, int position, int otherPosition,
                                     int timeAhead, boolean continues, boolean inSeat) {
        int numberOfPairs = group.numberOfPairs();
        for (int i = group.firstPair(pairedPosition, forward); i < numberOfPairs && group.pairTrip(i,
                forward) == pairedPosition; i++) {
            int partner = group.pairPartner(i, forward);
            int otherTransferTime = transferTime(group, otherPosition, partner, continues, inSeat);
            if (otherTransferTime == NOT_POSSIBLE) {
                continue;
            }
            int transferTime = transferTime(group, position, partner, continues, inSeat);
            if (transferTime == NOT_POSSIBLE || transferTime - otherTransferTime > timeAhead) {
                return false;
            }
        }
        return true;
    }

    /**
     * Gets the time the rule of a known trip and another trip takes, see
     * {@link #transferTime(TripTransfers.Group, int)}.
     *
     * @param continues whether a vehicle continues between the calls, see {@link #continuesAt}.
     * @param inSeat    whether only a rule to stay on board allows the change.
     */
    private int transferTime(TripTransfers.Group group, int knownPosition, int position, boolean continues,
                             boolean inSeat) {
        int rule = rule(group, knownPosition, position, continues);
        return inSeat && rule != TripTransfers.IN_SEAT ? NOT_POSSIBLE : transferTime(group, rule);
    }

    /**
     * Whether a vehicle continues between two calls of the routes of a group of trip transfers at its stops: from the
     * last call there of the route the group starts from to the first call there of the route it ends at, as a trip is
     * linked to the next one from its last stop to that trip's first. At the other calls of a route calling at the stop
     * twice, no one stays on board.
     *
     * @param knownOffset the position of the call of the known trip on its route.
     * @param offset      the position of the call of the other trip on its route.
     */
    private boolean continuesAt(TripTransfers.Group group, int knownOffset, int offset) {
        if (group.fromOffsets.length == 0 || group.toOffsets.length == 0) {
            return false;
        }
        int lastFromOffset = group.fromOffsets[group.fromOffsets.length - 1];
        int firstToOffset = group.toOffsets[0];
        return forward ? knownOffset == lastFromOffset && offset == firstToOffset : knownOffset == firstToOffset && offset == lastFromOffset;
    }

    /**
     * Gets the rule of a group of trip transfers for a known trip and another trip, by their positions on their routes:
     * staying on board only where the vehicle continues as the other trip (see {@link #continuesAt} and
     * {@link #isSameVehicle}), else the next rule that applies, and as the stops allow where that is to stay on board
     * too.
     */
    private int rule(TripTransfers.Group group, int knownPosition, int position, boolean continues) {
        int rule = forward ? group.rule(knownPosition, position, continues) : group.rule(position, knownPosition,
                continues);
        return rule == TripTransfers.IN_SEAT && !continues ? TripTransfers.DEFAULT : rule;
    }

    /**
     * Adds a boarding found along a group of trip transfers for the next round, unless the labels at the stop board its
     * trip anyway, see {@link #boardsAtStop}.
     */
    private void addPendingBoarding(TripTransfers.Group group, int call, int targetOffset, ActiveTrip activeTrip,
                                    int arrivalIdx, int routeIdx, boolean continues, boolean inSeat,
                                    FoundBoarding found) {
        TransferTarget target = found.target();
        // the labels of a query of several passes may be of a pass before, which boarded after them; and a call that
        // picks up no one is not boarded at the stop
        boolean boardingCall = (forward ? group.toBoarding : group.fromAlighting)[call];
        if (!severalPasses && boardingCall && boardsAtStop(forward ? group.toStopIdx : group.fromStopIdx,
                target.entryTime())) {
            return;
        }

        // the labels the boarding follows: the trip of this route, and between two stops, the transfer as a walk, or
        // staying on board, which is no walk but tells the stop the next trip leaves from (routing backward: reaches)
        QueryState.Label previousLabel = new QueryState.Label(found.entryTime(), found.time(),
                QueryState.LabelType.ROUTE, routeIdx, found.position(), arrivalIdx, labelBefore(activeTrip, found));
        if (!group.isAtOneStop()) {
            boolean sameVehicle = isSameVehicle(found.time(), target.entryTime(), target.dayIndex() - found.dayIndex());
            int rule = rule(group, found.position(), target.tripOffset(), continues && sameVehicle);
            QueryState.LabelType type = rule == TripTransfers.IN_SEAT ? QueryState.LabelType.IN_SEAT : QueryState.LabelType.TRANSFER;
            previousLabel = new QueryState.Label(found.time(), found.time() + timeDirection * target.transferTime(),
                    type, QueryState.NO_INDEX, QueryState.NO_INDEX, forward ? group.toStopIdx : group.fromStopIdx,
                    previousLabel);
        }
        addPendingBoarding(forward ? group.toRouteIdx : group.fromRouteIdx, targetOffset,
                new ActiveTrip(target.tripOffset(), target.entryTime(), target.dayTimeOffset(), previousLabel,
                        target.stopTimes(), target.firstStopTimeIdx(), target.dayIndex(), target.entryOffset(),
                        new BoardingByRule(group, found.position(), found.time(), found.dayIndex(), continues,
                                inSeat)));
    }

    /**
     * Gets the label a trip of the active trip's route is boarded after where the active trip was: that of the active
     * trip, unless the active trip was boarded along a trip transfer between two stops, whose rule for the trip gives
     * it a walk or staying on board of its own.
     */
    private QueryState.Label labelBefore(ActiveTrip activeTrip, FoundBoarding found) {
        QueryState.Label label = activeTrip.previousLabel;
        BoardingByRule byRule = activeTrip.byRule;
        boolean active = found.dayIndex() == activeTrip.dayIndex && found.position() == activeTrip.tripOffset;
        if (active || byRule == null || byRule.group().isAtOneStop()) {
            return label;
        }

        TripTransfers.Group group = byRule.group();
        boolean sameVehicle = isSameVehicle(byRule.knownTime(), found.entryTime(),
                found.dayIndex() - byRule.knownDayIndex());
        int rule = rule(group, byRule.knownPosition(), found.position(), byRule.continues() && sameVehicle);
        QueryState.LabelType type = rule == TripTransfers.IN_SEAT ? QueryState.LabelType.IN_SEAT : QueryState.LabelType.TRANSFER;
        int time = byRule.knownTime() + timeDirection * transferTime(group, rule);
        return new QueryState.Label(byRule.knownTime(), time, type, QueryState.NO_INDEX, QueryState.NO_INDEX,
                label.stopIdx(), label.previous());
    }

    /**
     * Whether the labels at a stop let the scan board a trip leaving at a time (arriving, routing backward), as it does
     * in the round after them: that trip or an earlier one is then boarded at the stop with every later trip, so it
     * covers a boarding of that trip along a trip transfer (see {@link #covers}), with as many transfers or fewer.
     */
    private boolean boardsAtStop(int stopIdx, int time) {
        int bestTime = queryState.getComparableBestTime(stopIdx);
        if (bestTime == (forward ? INFINITY : -INFINITY)) {
            return false;
        }
        int transferTime = Math.max(stops[stopIdx].sameStopTransferTime(), minTransferDuration);
        return !isBetter(time, bestTime + timeDirection * transferTime);
    }

    /**
     * Whether a trip of the active trip's route can be boarded where the active trip was, as it is no earlier than the
     * active trip (no later, routing backward): every such trip can, unless the active trip was boarded along a trip
     * transfer, which then has to allow the trip too.
     *
     * @param position  the position of the trip on the route.
     * @param entryTime the time the trip is boarded at (alighted from, routing backward) where the active trip was.
     * @param dayIndex  the index of the day of the trip among the days to scan.
     */
    private boolean isBoardedLikeActiveTrip(ActiveTrip activeTrip, int position, int entryTime, int dayIndex) {
        BoardingByRule byRule = activeTrip.byRule;
        return byRule == null || changeTime(byRule.group(), byRule.knownPosition(), byRule.knownTime(), position,
                entryTime, dayIndex - byRule.knownDayIndex(), byRule.continues(), byRule.inSeat()) != NOT_POSSIBLE;
    }

    /**
     * Adds a boarding found along a trip transfer for the next round, unless the pass has made it already, or one at
     * the same stop of the route covers it (see {@link #covers}); it replaces those it covers. An earlier trip alone
     * does not cover a later one: the later one may change to trips the earlier one may not.
     */
    private void addPendingBoarding(int routeIdx, int stopOffset, ActiveTrip trip) {
        PendingBoarding pendingBoarding = new PendingBoarding(stopOffset, trip);
        if (madeBoardings.contains(pendingBoarding.key())) {
            return;
        }
        if (nextPendingBoardings == null) {
            nextPendingBoardings = new HashMap<>();
        }
        List<PendingBoarding> boardings = nextPendingBoardings.computeIfAbsent(routeIdx, _ -> new ArrayList<>(1));
        for (PendingBoarding boarding : boardings) {
            if (boarding.stopOffset() == stopOffset && covers(boarding.trip(), trip, stopOffset)) {
                return;
            }
        }
        boardings.removeIf(
                boarding -> boarding.stopOffset() == stopOffset && covers(trip, boarding.trip(), stopOffset));
        boardings.add(pendingBoarding);
    }

    /**
     * Finds the trip a group of trip transfers allows changing to at a call from a trip of a day to scan, see
     * {@link #findTripTransferTarget(TripTransfers.Group, int, int, int, int, boolean, boolean)}. The trip found
     * depends on the timetable and the configuration of the query alone, so a query of several passes, which finds the
     * same changes pass after pass, keeps it for each call.
     *
     * @param call          the number of the call among the calls of the route at the stop of the group.
     * @param knownOffset   the position of the call of the known trip on its route.
     * @param knownDayIndex the index of the day of the known trip among the days to scan.
     * @param knownTrip     the number of the known trip among the trips of its route on that day.
     * @param continues     whether a vehicle continues between the calls, see {@link #continuesAt}.
     */
    private @Nullable TransferTarget findTripTransferTarget(TripTransfers.Group group, int call, int offset,
                                                            int knownOffset, int knownPosition, int time,
                                                            int knownDayIndex, int knownTrip, boolean continues) {
        if (knownTargets == null) {
            return findTripTransferTarget(group, offset, knownPosition, time, knownDayIndex, continues, false);
        }

        int knownRouteIdx = forward ? group.fromRouteIdx : group.toRouteIdx;
        KnownTargets known = knownTargets[group.index];
        if (known == null) {
            int numberOfTrips = 0;
            for (DayStopTimes day : days) {
                numberOfTrips += day.numberOfTrips(knownRouteIdx);
            }
            known = new KnownTargets(numberOfTrips, (forward ? group.toOffsets : group.fromOffsets).length);
            knownTargets[group.index] = known;
        }

        int trip = call * known.numberOfTrips + knownTrip;
        for (int dayIndex = 0; dayIndex < knownDayIndex; dayIndex++) {
            trip += days[dayIndex].numberOfTrips(knownRouteIdx);
        }
        // a route that calls at the stop of the group twice changes at either call, by the rules of that call
        if (known.offsets[trip] != knownOffset) {
            known.offsets[trip] = knownOffset;
            known.targets[trip] = findTripTransferTarget(group, offset, knownPosition, time, knownDayIndex, continues,
                    false);
        }

        return known.targets[trip];
    }

    /**
     * Finds the trip a group of trip transfers allows changing to from a trip reaching the stop the group starts at, at
     * a time: the first trip of the route the group ends at that leaves its stop once the transfer of the pair of trips
     * has taken its time, on the days to scan. Routing backward, the trip known is the one the group ends at, leaving
     * at the time, and the trip found the last of the route the group starts from arriving in time for it. The trips
     * are read in their order until one is possible: a trip transfer may refuse a trip and allow a later one, or allow
     * a change in no time to a trip leaving much later.
     *
     * @param group         the group.
     * @param offset        the position of the call of the route at the stop the trip is found at.
     * @param knownPosition the position of the known trip on its route.
     * @param time          the time the known trip reaches (routing backward: leaves) its stop.
     * @param knownDayIndex the index of the day of the known trip among the days to scan.
     * @param continues     whether a vehicle continues between the calls, see {@link #continuesAt}.
     * @param inSeat        whether only a rule to stay on board allows the change.
     * @return the trip, or null if no trip of the route is possible.
     */
    private @Nullable TransferTarget findTripTransferTarget(TripTransfers.Group group, int offset, int knownPosition,
                                                            int time, int knownDayIndex, boolean continues,
                                                            boolean inSeat) {
        int routeIdx = forward ? group.toRouteIdx : group.fromRouteIdx;
        int tripStopTimes = 2 * (firstRouteStops[routeIdx + 1] - firstRouteStops[routeIdx]);

        TransferTarget best = null;
        for (int dayIndex = 0; dayIndex < days.length; dayIndex++) {
            DayStopTimes day = days[dayIndex];
            int numberOfTrips = day.numberOfTrips(routeIdx);
            if (numberOfTrips == 0) {
                continue;
            }

            int timeOffset = timeDirection * (dayIndex + startDayOffset) * SECONDS_IN_DAY;
            int firstTripTimeIdx = day.routeStopTimes()[routeIdx] + 2 * offset + (forward ? 1 : 0);
            int trip = findFirstPossibleTrip(day.stopTimes(), firstTripTimeIdx, tripStopTimes, numberOfTrips,
                    time - timeOffset);
            for (; trip >= 0 && trip < numberOfTrips; trip += timeDirection) {
                int tripTime = day.stopTimes()[firstTripTimeIdx + trip * tripStopTimes] + timeOffset;
                if (best != null && !isBetter(tripTime, best.entryTime())) {
                    break;
                }

                int position = day.tripPosition(routeIdx, trip);
                int transferTime = changeTime(group, knownPosition, time, position, tripTime, dayIndex - knownDayIndex,
                        continues, inSeat);
                if (transferTime == NOT_POSSIBLE) {
                    continue;
                }

                best = new TransferTarget(position, tripTime, timeOffset, day.stopTimes(),
                        day.routeStopTimes()[routeIdx] + trip * tripStopTimes, dayIndex, offset, transferTime);
                break;
            }
        }

        return best;
    }

    /**
     * Gets the time a group of trip transfers takes to change from a known trip to another trip, or
     * {@link #NOT_POSSIBLE} if the rule of the pair refuses the change or the other trip leaves (arrives, routing
     * backward) too early (late) for it. Only a trip the vehicle continues as is stayed on board of, see
     * {@link #isSameVehicle}: a trip of another day is changed to by the next rule.
     *
     * @param knownPosition the position of the known trip on its route.
     * @param time          the time the known trip reaches (routing backward: leaves) its stop.
     * @param position      the position of the other trip on its route.
     * @param tripTime      the time the other trip leaves (routing backward: reaches) its stop.
     * @param daysApart     the days to scan from the day of the known trip to the day of the other trip, in the
     *                      direction of the search.
     * @param continues     whether a vehicle continues between the calls, see {@link #continuesAt}.
     * @param inSeat        whether only a rule to stay on board allows the change.
     */
    private int changeTime(TripTransfers.Group group, int knownPosition, int time, int position, int tripTime,
                           int daysApart, boolean continues, boolean inSeat) {
        int rule = rule(group, knownPosition, position, continues && isSameVehicle(time, tripTime, daysApart));
        if (inSeat && rule != TripTransfers.IN_SEAT) {
            return NOT_POSSIBLE;
        }
        int transferTime = transferTime(group, rule);
        if (transferTime == NOT_POSSIBLE || isBetter(tripTime, time + timeDirection * transferTime)) {
            return NOT_POSSIBLE;
        }
        return transferTime;
    }

    /**
     * Gets the time a rule of a group of trip transfers takes for the search, or {@link #NOT_POSSIBLE}: at one stop at
     * least the minimum transfer duration of the query, as the same stop transfer time, and between two stops the time
     * and that duration, as a walk, which is no longer than the longest walk of the query.
     */
    private int transferTime(TripTransfers.Group group, int rule) {
        if (rule == TripTransfers.IN_SEAT) {
            return 0;
        } else if (rule == TripTransfers.NOT_POSSIBLE) {
            return NOT_POSSIBLE;
        }

        int time = switch (rule) {
            case TripTransfers.STOP_TIME -> group.stopTime;
            case TripTransfers.DEFAULT -> group.defaultTime;
            default -> rule;
        };
        if (time == TripTransfers.NOT_POSSIBLE) {
            return NOT_POSSIBLE;
        } else if (group.isAtOneStop()) {
            return Math.max(time, minTransferDuration);
        }
        return time > maxWalkDuration ? NOT_POSSIBLE : time + minTransferDuration;
    }

    /**
     * Gets the time a trip reaches a stop of its route at: its arrival, or routing backward its departure.
     */
    private int getArrivalTime(ActiveTrip trip, int stopOffset) {
        int stopTimeIndex = trip.firstStopTimeIdx + 2 * stopOffset;
        return trip.stopTimes[forward ? stopTimeIndex : stopTimeIndex + 1] + trip.dayTimeOffset;
    }

    /**
     * Whether a trip of the route reaches the stop for the search: sets down passengers there, or routing backward,
     * picks them up there, since the search then rides it from the stop on.
     */
    private boolean canArrive(int routeStopIdx) {
        return forward ? alightingAllowed[routeStopIdx] : boardingAllowed[routeStopIdx];
    }

    /**
     * Whether a trip of the route can be taken at the stop for the search: picks up passengers there, or routing
     * backward, sets them down there, since the search then rides it to the stop.
     */
    private boolean canBoard(int routeStopIdx) {
        return forward ? boardingAllowed[routeStopIdx] : alightingAllowed[routeStopIdx];
    }

    /**
     * Gets the time of a trip at a stop of its route that a trip boarded at the stop is compared by: its departure, or
     * routing backward its arrival.
     */
    private int getTripTime(ActiveTrip trip, int stopOffset) {
        int stopTimeIndex = trip.firstStopTimeIdx + 2 * stopOffset;
        // the stopTimeIndex points to the arrival time of the stop and stopTimeIndex + 1 to the departure time
        return trip.stopTimes[forward ? stopTimeIndex + 1 : stopTimeIndex] + trip.dayTimeOffset;
    }

    /**
     * This method checks if a trip can be entered at the stop in the current round. A trip can be entered if the stop
     * was reached in a previous round, and is not the first (targetTime) / last (sourceTime) stop of a trip or (for
     * performance reasons) assuming that this check is only run when not traveling with an active trip, the stop was
     * not marked in a previous round (i.e., the lasts round trip query would be repeated).
     *
     * @param stopTime         the time at the stop.
     * @param stopIdx          the index of the stop to check if a trip can be entered.
     * @param stopOffset       the offset of the stop in the route.
     * @param furthestTripTime the furthest trip time of the current route, see {@link #getFurthestTripTimeOfRoute}.
     * @param numberOfStops    the number of stops of the current route.
     */
    private boolean canEnterAtStop(int stopTime, int stopIdx, int stopOffset, int furthestTripTime, int numberOfStops) {
        int unreachableValue = forward ? INFINITY : -INFINITY;
        if (stopTime == unreachableValue) {
            return false;
        }

        // no trip of the route departs after the time at the stop (arrives before it, routing backward)
        if (isBetter(furthestTripTime, stopTime)) {
            return false;
        }

        if (!queryState.isMarkedThisRound(stopIdx)) {
            // this stop has already been scanned in previous round without improved target time
            return false;
        }

        // the last stop in the route (the first, routing backward) has no trip to enter; else a marked stop is found
        return forward ? stopOffset + 1 != numberOfStops : stopOffset != 0;
    }

    /**
     * Get the latest possible stop time for a route on all days to scan (for time type DEPARTURE) or the earliest
     * possible stop time for a route on all days to scan (for time type ARRIVAL).
     * <p>
     * Returns -INFINITY for DEPARTURE and INFINITY for ARRIVAL if no trip is possible. The time is the same at every
     * stop of the route and in every round of the query, so it is read from the days once per route.
     *
     * @param routeIdx the index of the route to get the furthest trip time from.
     * @return the furthest trip time of the route.
     */
    private int getFurthestTripTimeOfRoute(int routeIdx) {
        int furthestTripTime = furthestTripTimes[routeIdx];
        if (furthestTripTime == NOT_READ) {
            furthestTripTime = readFurthestTripTimeOfRoute(routeIdx);
            furthestTripTimes[routeIdx] = furthestTripTime;
        }

        return furthestTripTime;
    }

    private int readFurthestTripTimeOfRoute(int routeIdx) {
        // every day counts, since trips of one service day can run after trips of the next (e.g. after midnight)
        int furthestTripTime = forward ? -INFINITY : INFINITY;
        for (int dayIndex = 0; dayIndex < days.length; dayIndex++) {
            // the latest trip time for departure and the earliest for arrival
            int time = forward ? days[dayIndex].routeLatest()[routeIdx] : days[dayIndex].routeEarliest()[routeIdx];
            if (time == RaptorTripMaskProvider.RouteTripMask.NO_TRIP) {
                continue;
            }

            time += timeDirection * (dayIndex + startDayOffset) * SECONDS_IN_DAY;
            furthestTripTime = forward ? Math.max(furthestTripTime, time) : Math.min(furthestTripTime, time);
        }

        return furthestTripTime;
    }

    /**
     * <p>This method checks if the time at a stop can be improved by arriving or departing with the active trip, if so
     * the stop is marked for the next round and the time is updated. If the time is improved it is clear that an
     * earlier or later trip (based on the TimeType) is not possible and the method returns false.</p>
     * <p>If the time was not improved, an additional check will be needed to figure out if an earlier or later trip
     * from the stop is possible within the current round, thus the method returns true. The arrival may still be the
     * best on a trip at the stop, though a walk or the start reached the stop in time for an earlier trip: then it is
     * kept as the arrival to walk on from, see {@link QueryState}.</p>
     *
     * @param targetTime      the stop time to check for an earlier or later trip.
     * @param activeTrip      the active trip to check for an earlier or later trip.
     * @param bestStopTime    the earliest or latest time at the stop based on the TimeType.
     * @param stopIdx         the index of the stop to check for an earlier or later trip.
     * @param currentRouteIdx the index of the current route.
     * @return true if an earlier or later trip is possible, false otherwise.
     */
    private boolean checkIfTripIsPossibleAndUpdateMarks(int targetTime, ActiveTrip activeTrip, int bestStopTime,
                                                        int stopIdx, int thisRound, int lastRound,
                                                        int currentRouteIdx) {
        // at a stop that refuses transfers, an arrival on a trip boards no other trip, so it is not one for boarding
        boolean isImproved = !stops[stopIdx].refusesTransfers() && (forward ? targetTime < bestStopTime : targetTime > bestStopTime);
        // an arrival beyond the time limit sets no label: an earlier trip may still be boarded at the stop
        boolean isInTime = !isBeyondTimeLimit(targetTime);

        if (isImproved && isInTime) {
            queryState.setBestTime(stopIdx, targetTime);

            QueryState.Label label = routeLabel(activeTrip, targetTime, currentRouteIdx, stopIdx);
            queryState.setLabel(thisRound, stopIdx, label);
            queryState.setTripLabel(stopIdx, label);
            queryState.mark(stopIdx);

            return false;
        } else {
            if (isInTime && boardsAfterStarts(stopIdx, targetTime)) {
                queryState.setLabel(thisRound, stopIdx, routeLabel(activeTrip, targetTime, currentRouteIdx, stopIdx));
                queryState.mark(stopIdx);
            }
            if (isInTime && isBetter(targetTime, queryState.getBestTripTime(stopIdx))) {
                // the earliest arrival on a trip so far, which walks start from
                queryState.setTripLabel(stopIdx, routeLabel(activeTrip, targetTime, currentRouteIdx, stopIdx));
            }

            // a stop not reached in the last round of this pass has no label to board an earlier trip from: a label of
            // a pass before, which a range query keeps, belongs to another departure
            QueryState.Label previous = queryState.isMarkedThisRound(stopIdx) ? queryState.getLabel(lastRound,
                    stopIdx) : null;

            boolean isImprovedInSameRound = previous == null || (forward ? previous.targetTime() >= targetTime : previous.targetTime() <= targetTime);
            // an earlier (later, routing backward) trip can only be boarded after a label of the round before
            return !isImprovedInSameRound;
        }
    }

    /**
     * Find the possible trip on the route for the given trip mask. This loops through all trips departing or arriving
     * from a given stop for a given route and returns details about the first or last trip that can be taken (departing
     * after or arriving before the time of the previous round at this stop and accounting for transfer constraints).
     * The first or last trip is looked for over all days to scan, since trips of one service day can run after trips of
     * the next, e.g. trips after midnight stored as 24:30 of one day and as 00:15 of the next.
     *
     * @param stopIdx       the index of the stop to find the possible trip from.
     * @param stop          the stop to find the possible trip from.
     * @param stopOffset    the offset of the stop in the route.
     * @param routeIdx      the index of the route to find the possible trip on.
     * @param numberOfStops the number of stops of the route.
     * @param lastRound     the last round.
     */
    private @Nullable ActiveTrip findPossibleTrip(int stopIdx, Stop stop, int stopOffset, int routeIdx,
                                                  int numberOfStops, int lastRound) {
        QueryState.Label label = queryState.getLabel(lastRound, stopIdx);
        assert label != null : "a stop to board at has a label of the last round";
        return findPossibleTripAfter(label, stop, stopOffset, routeIdx, numberOfStops);
    }

    /**
     * Finds the possible trip on a route after a label at a stop, or under a limit of the first trip, after any label
     * that starts a journey there if the label does: a later one may be in time for a trip beyond the limit of an
     * earlier one. The labels are in the order of their times, so the first that is in time for a trip finds the best
     * one; if the stop's own label is in time for it too, the trip is boarded without the walk.
     */
    private @Nullable ActiveTrip findPossibleTripAfter(QueryState.Label label, Stop stop, int stopOffset, int routeIdx,
                                                       int numberOfStops) {
        if (firstTripLimit == NO_LIMIT || !isStartOfJourney(label)) {
            return findPossibleTrip(label, stop, stopOffset, routeIdx, numberOfStops);
        }

        for (QueryState.Label startLabel : queryState.getStartLabels(label.stopIdx())) {
            ActiveTrip trip = findPossibleTrip(startLabel, stop, stopOffset, routeIdx, numberOfStops);
            if (trip == null) {
                continue;
            }
            QueryState.Label ownLabel = startLabel.type() == QueryState.LabelType.INITIAL ? null : queryState.getOwnStartLabel(
                    label.stopIdx());
            if (ownLabel == null) {
                return trip;
            }
            return better(findPossibleTrip(ownLabel, stop, stopOffset, routeIdx, numberOfStops), trip);
        }
        return null;
    }

    /**
     * Finds the possible trip on a route after a label at a stop, see
     * {@link #findPossibleTrip(int, Stop, int, int, int, int)}.
     */
    private @Nullable ActiveTrip findPossibleTrip(QueryState.Label previousLabel, Stop stop, int stopOffset,
                                                  int routeIdx, int numberOfStops) {
        // this is the reference time, where we can depart after or arrive earlier
        int referenceTime = previousLabel.targetTime();
        if (previousLabel.type() == QueryState.LabelType.ROUTE) {
            // no trip is changed for another at a stop that refuses transfers
            if (stop.refusesTransfers()) {
                return null;
            }
            referenceTime += forward ? Math.max(stop.sameStopTransferTime(), minTransferDuration) : -Math.max(
                    stop.sameStopTransferTime(), minTransferDuration);
        }

        // the first trip of a journey may have to leave within a limit of its start
        boolean limited = firstTripLimit != NO_LIMIT && isStartOfJourney(previousLabel);
        int limitTime = limited ? previousLabel.targetTime() + timeDirection * firstTripLimit : 0;

        ActiveTrip possibleTrip = null;
        // the day loop of addStopTimesInRange, kept inline on the hot path
        //noinspection DuplicatedCode
        for (int dayIndex = 0; dayIndex < days.length; dayIndex++) {
            DayStopTimes day = days[dayIndex];
            int numberOfTrips = day.numberOfTrips(routeIdx);
            // the route does not run on the day, it has no earliest and latest trip time to add the day's offset to
            if (numberOfTrips == 0) {
                continue;
            }

            int dayOffset = dayIndex + startDayOffset;
            int timeOffset = timeDirection * dayOffset * SECONDS_IN_DAY;
            int earliestTripTime = day.routeEarliest()[routeIdx] + timeOffset;
            int latestTripTime = day.routeLatest()[routeIdx] + timeOffset;

            // check if the day has any trips relevant
            if ((forward ? latestTripTime < referenceTime : referenceTime < earliestTripTime)) {
                continue;
            }

            // check if any trip of the day can be better than the one found on a previous day
            int nearestTripTime = forward ? earliestTripTime : latestTripTime;
            if (possibleTrip != null && !isBetter(nearestTripTime, possibleTrip.entryTime())) {
                continue;
            }

            // with its nearest trip time beyond a limit, so is every trip of the day: its stop times need not be read
            if ((limited && isBetter(limitTime, nearestTripTime)) || isBeyondTimeLimit(nearestTripTime)) {
                continue;
            }

            // the first possible trip of a day is the best of the day: the trips keep their order at every stop
            int tripStopTimes = 2 * numberOfStops;
            int firstTripTimeIdx = day.routeStopTimes()[routeIdx] + 2 * stopOffset + (forward ? 1 : 0);
            int trip = findFirstPossibleTrip(day.stopTimes(), firstTripTimeIdx, tripStopTimes, numberOfTrips,
                    referenceTime - timeOffset);
            if (trip == NO_TRIP_FOUND) {
                continue;
            }

            int tripTime = day.stopTimes()[firstTripTimeIdx + trip * tripStopTimes] + timeOffset;
            // beyond the limit, so is every later trip of the day
            if ((limited && isBetter(limitTime, tripTime)) || isBeyondTimeLimit(tripTime)) {
                continue;
            }
            if (possibleTrip == null || isBetter(tripTime, possibleTrip.entryTime())) {
                possibleTrip = new ActiveTrip(day.tripPosition(routeIdx, trip), tripTime, timeOffset, previousLabel,
                        day.stopTimes(), day.routeStopTimes()[routeIdx] + trip * tripStopTimes, dayIndex, stopOffset,
                        null);
            }
        }

        return possibleTrip;
    }

    /**
     * Finds the first trip of a route on a day that can be taken at a stop: the first leaving at or after a time, or
     * routing backward the last arriving at or before it. The trips are read at the stop one after the other, or, if
     * the route runs many on the day, by binary search: they keep their order at every stop.
     *
     * @param stopTimes        the stop times of the day.
     * @param firstTripTimeIdx the index of the time of the route's first trip of the day at the stop: its departure, or
     *                         routing backward its arrival.
     * @param tripStopTimes    the number of stop times of a trip, the distance between the times of two trips.
     * @param numberOfTrips    the number of trips of the route on the day.
     * @param time             the time, relative to the day.
     * @return the number of the trip among the route's trips of the day, or {@link #NO_TRIP_FOUND}.
     */
    private int findFirstPossibleTrip(int[] stopTimes, int firstTripTimeIdx, int tripStopTimes, int numberOfTrips,
                                      int time) {
        if (numberOfTrips < BINARY_SEARCH_MIN_TRIPS) {
            if (forward) {
                for (int trip = 0; trip < numberOfTrips; trip++) {
                    if (stopTimes[firstTripTimeIdx + trip * tripStopTimes] >= time) {
                        return trip;
                    }
                }
            } else {
                for (int trip = numberOfTrips - 1; trip >= 0; trip--) {
                    if (stopTimes[firstTripTimeIdx + trip * tripStopTimes] <= time) {
                        return trip;
                    }
                }
            }
            return NO_TRIP_FOUND;
        }

        // the number of trips before the first trip leaving at or after the time (forward), or after the last trip
        // arriving at or before it (backward)
        int low = 0;
        int high = numberOfTrips;
        while (low < high) {
            int middle = (low + high) >>> 1;
            int tripTime = stopTimes[firstTripTimeIdx + middle * tripStopTimes];
            if (forward ? tripTime < time : tripTime <= time) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        if (forward) {
            return low < numberOfTrips ? low : NO_TRIP_FOUND;
        }
        return low > 0 ? low - 1 : NO_TRIP_FOUND;
    }

    /**
     * Whether a trip time is better than another for the time type: earlier when departing, later when arriving.
     */
    private boolean isBetter(int time, int otherTime) {
        return forward ? time < otherTime : time > otherTime;
    }

    /**
     * Gets the departure times (arrival times, when routing backward) of the trips of all routes at a stop in a range,
     * on all days to scan, at every position of the stop on a route where a trip can be boarded: not at its last stop
     * (routing backward: its first stop), nor where it does not pick up passengers (set them down).
     *
     * @param stopIdx  the index of the stop.
     * @param minValue the earliest time to get.
     * @param maxValue the latest time to get.
     * @return the times in the range, in no particular order.
     */
    List<Integer> getTripTimesAtStop(int stopIdx, int minValue, int maxValue) {
        List<Integer> tripTimes = new ArrayList<>();
        Stop stop = stops[stopIdx];
        int stopRouteEndIdx = stop.stopRouteIdx() + stop.numberOfRoutes();
        int firstOffset = forward ? 0 : 1;
        for (int stopRouteIdx = stop.stopRouteIdx(); stopRouteIdx < stopRouteEndIdx; stopRouteIdx++) {
            int routeIdx = stopRoutes[stopRouteIdx];
            int numberOfStops = firstRouteStops[routeIdx + 1] - firstRouteStops[routeIdx];
            for (int stopOffset = firstOffset; stopOffset < firstOffset + numberOfStops - 1; stopOffset++) {
                int routeStopIdx = firstRouteStops[routeIdx] + stopOffset;
                if (routeStops[routeStopIdx] == stopIdx && canBoard(routeStopIdx)) {
                    addStopTimesInRange(tripTimes, routeIdx, numberOfStops, stopOffset, minValue, maxValue);
                }
            }
        }

        return tripTimes;
    }

    /**
     * Adds the stop times (departures, or arrivals when routing backward) at a position on a route in a time range.
     *
     * @param stopTimesInRange the stop times to add to.
     * @param routeIdx         the index of the route.
     * @param numberOfStops    the number of stops of the route.
     * @param stopOffset       the position of the stop on the route.
     * @param minValue         the earliest time to add.
     * @param maxValue         the latest time to add.
     */
    private void addStopTimesInRange(List<Integer> stopTimesInRange, int routeIdx, int numberOfStops, int stopOffset,
                                     int minValue, int maxValue) {
        // the day loop of findPossibleTrip, kept inline on the hot path
        //noinspection DuplicatedCode
        for (int dayIndex = 0; dayIndex < days.length; dayIndex++) {
            DayStopTimes day = days[dayIndex];
            int numberOfTrips = day.numberOfTrips(routeIdx);
            // the route does not run on the day, it has no earliest and latest trip time to add the day's offset to
            if (numberOfTrips == 0) {
                continue;
            }

            int dayOffset = dayIndex + startDayOffset;
            int timeOffset = timeDirection * dayOffset * SECONDS_IN_DAY;
            int earliestTripTime = day.routeEarliest()[routeIdx] + timeOffset;
            int latestTripTime = day.routeLatest()[routeIdx] + timeOffset;

            // check if the day has any trips relevant; routing backward, the days to scan run back in time
            if (latestTripTime < minValue || earliestTripTime > maxValue) {
                continue;
            }

            int tripStopTimes = 2 * numberOfStops;
            // the departure at the stop, or the arrival when routing backward
            int firstTripTimeIdx = day.routeStopTimes()[routeIdx] + 2 * stopOffset + (forward ? 1 : 0);
            for (int trip = 0; trip < numberOfTrips; trip++) {
                int stopTime = day.stopTimes()[firstTripTimeIdx + trip * tripStopTimes] + timeOffset;
                if (stopTime >= minValue && stopTime <= maxValue) {
                    stopTimesInRange.add(stopTime);
                }
            }
        }
    }

    /**
     * A trip taken on a route.
     *
     * @param tripOffset       the position of the trip among all trips of its route, which gives its id.
     * @param entryTime        the time the trip is boarded at (alighted from, routing backward).
     * @param dayTimeOffset    the offset of the trip's day from the reference day, in seconds.
     * @param previousLabel    the label the trip is boarded after.
     * @param stopTimes        the stop times of the trip's day.
     * @param firstStopTimeIdx the index of the trip's arrival at the first stop of its route in {@code stopTimes}.
     * @param dayIndex         the index of the trip's day among the days to scan.
     * @param entryOffset      the position on the route of the stop the trip is boarded at (alighted from).
     * @param byRule           the trip transfer the trip is boarded along, or null if it is boarded at a stop.
     */
    private record ActiveTrip(int tripOffset, int entryTime, int dayTimeOffset, QueryState.Label previousLabel,
                              int[] stopTimes, int firstStopTimeIdx, int dayIndex, int entryOffset,
                              @Nullable BoardingByRule byRule) {
    }

    /**
     * A trip transfer a trip is boarded along: its group, and the trip changed from with the time it reaches the stop
     * and its day among the days to scan (routing backward: the trip changed to, with the time it leaves), whether a
     * vehicle continues between the calls (see {@link #continuesAt}), and whether only a rule to stay on board allows
     * it, where the rider can neither alight nor board.
     */
    private record BoardingByRule(TripTransfers.Group group, int knownPosition, int knownTime, int knownDayIndex,
                                  boolean continues, boolean inSeat) {

        /**
         * Whether another boarding is along the same group of trip transfers from the same trip by the same rules, at
         * any time: a trip that calls at the stop twice changes by other rules where the vehicle continues, and so does
         * the trip of another day, as the vehicle continues as the trips of one service day alone, see
         * {@link #isSameVehicle}.
         */
        boolean changesLike(BoardingByRule other) {
            boolean daysAlike = knownDayIndex == other.knownDayIndex || !continues || !group.inSeat;
            return group == other.group && knownPosition == other.knownPosition && continues == other.continues && inSeat == other.inSeat && daysAlike;
        }
    }

    /**
     * A trip to board at a stop of its route in the next round, found along a trip transfer.
     *
     * @param stopOffset the position of the stop on the route.
     * @param trip       the trip, boarded after the labels of the trip transfer.
     */
    private record PendingBoarding(int stopOffset, ActiveTrip trip) {

        /**
         * What the boarding is made of: the trip, where it is boarded, and the trip transfer with the trip changed from
         * and its time, which tell the later trips it leads to.
         */
        BoardingKey key() {
            BoardingByRule byRule = Objects.requireNonNull(trip.byRule());
            return new BoardingKey(byRule.group().index, stopOffset, trip.dayIndex(), trip.tripOffset(),
                    byRule.knownPosition(), byRule.knownTime());
        }
    }

    /**
     * A boarding along a trip transfer, see {@link PendingBoarding#key()}.
     */
    private record BoardingKey(int group, int stopOffset, int dayIndex, int tripOffset, int knownPosition,
                               int knownTime) {
    }

    /**
     * The trips a group of trip transfers allows changing to from the trips of the route it starts from (routing
     * backward: ends at) on the days to scan, one day after the other, at each call of the other route: for each trip
     * and call, the call of the trip that the trip was found for, by its position on the route, and the trip found,
     * null for none.
     */
    private static final class KnownTargets {

        private final int numberOfTrips;
        private final int[] offsets;
        private final @Nullable TransferTarget[] targets;

        KnownTargets(int numberOfTrips, int numberOfCalls) {
            this.numberOfTrips = numberOfTrips;
            offsets = new int[numberOfTrips * numberOfCalls];
            Arrays.fill(offsets, NOT_READ);
            targets = new TransferTarget[numberOfTrips * numberOfCalls];
        }
    }

    /**
     * A boarding found along a group of trip transfers, see {@link #addPendingBoarding}.
     *
     * @param target    the trip to board.
     * @param position  the position on its route of the trip changed from (routing backward: changed to).
     * @param time      the time that trip reaches (routing backward: leaves) the stop of the group.
     * @param entryTime the time that trip is boarded at (alighted from) where the active trip was.
     * @param dayIndex  the index of the day of that trip among the days to scan.
     */
    private record FoundBoarding(TransferTarget target, int position, int time, int entryTime, int dayIndex) {
    }

    /**
     * A trip that a trip transfer allows changing to, see {@link #findTripTransferTarget}.
     *
     * @param transferTime the time the trip transfer takes.
     */
    private record TransferTarget(int tripOffset, int entryTime, int dayTimeOffset, int[] stopTimes,
                                  int firstStopTimeIdx, int dayIndex, int entryOffset, int transferTime) {
    }

}
