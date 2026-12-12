package org.naviqore.raptor.router;

import org.jspecify.annotations.Nullable;
import org.naviqore.raptor.Connection;
import org.naviqore.raptor.Leg;
import org.naviqore.raptor.TimeType;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * Postprocessing of the RAPTOR algorithm results. Reconstructs connections from the labels per round.
 */
class LabelPostprocessor {

    private static final int SECONDS_IN_DAY = 86400;

    private final Stop[] stops;
    private final RouteTraversal routeTraversal;
    private final Route[] routes;
    private final int[] firstRouteStops;
    private final int[] routeStops;
    private final boolean[] boardingAllowed;
    private final boolean[] alightingAllowed;
    private final TripTransfers tripTransfers;

    private final TimeType timeType;
    private final int timeDirection;
    private final LocalDate referenceDate;
    private final ZoneId defaultZoneId;

    // of a range query, the latest time a connection may leave each source stop at (the earliest it may arrive at it,
    // routing backward): the last of the time window, see Query
    private final Map<Integer, Integer> latestSourceTimes = new HashMap<>();

    // the leg of each ride by its label: the connections of an isoline share most of their rides
    private final IdentityHashMap<QueryState.Label, RaptorLeg> rideLegs = new IdentityHashMap<>();

    /**
     * Postprocessor to convert labels into connections
     *
     * @param raptorData        the current raptor instance for access to the data structures.
     * @param timeType          the time type (arrival or departure).
     * @param referenceDate     the date whose UTC midnight the times of the query count from.
     * @param defaultZoneId     the time zone of a walk with no ride before or after it: the offset of the query's
     *                          time.
     * @param sourceStopIndices the indices of the source stops of the query.
     * @param sourceTimes       the times at the source stops, the start of the time window of a range query.
     * @param timeWindow        the time window of a range query in seconds, 0 for a query at the source times.
     */
    LabelPostprocessor(RaptorData raptorData, TimeType timeType, LocalDate referenceDate, ZoneId defaultZoneId,
                       int[] sourceStopIndices, int[] sourceTimes, int timeWindow) {
        this.stops = raptorData.getStopContext().stops();
        this.routeTraversal = raptorData.getRouteTraversal();
        this.routes = raptorData.getRouteTraversal().routes();
        this.firstRouteStops = raptorData.getRouteTraversal().firstRouteStops();
        this.routeStops = raptorData.getRouteTraversal().routeStops();
        this.boardingAllowed = raptorData.getRouteTraversal().boardingAllowed();
        this.alightingAllowed = raptorData.getRouteTraversal().alightingAllowed();
        this.tripTransfers = raptorData.getTripTransfers();
        this.timeType = timeType;
        this.timeDirection = timeType == TimeType.DEPARTURE ? 1 : -1;
        this.referenceDate = referenceDate;
        this.defaultZoneId = defaultZoneId;
        if (timeWindow > 0) {
            for (int i = 0; i < sourceStopIndices.length; i++) {
                latestSourceTimes.put(sourceStopIndices[i], sourceTimes[i] + timeDirection * (timeWindow - 1));
            }
        }
    }

    /**
     * Reconstructs isolines from a label per stop.
     *
     * @param labelPerStop the label to reconstruct the connection to each stop from, null for a stop not reached.
     * @return a map containing the connection to each stop reached by other than an initial label.
     */
    Map<String, Connection> reconstructIsolines(QueryState.@Nullable Label[] labelPerStop) {
        Map<String, Connection> isolines = new HashMap<>();
        for (int i = 0; i < labelPerStop.length; i++) {
            QueryState.Label label = labelPerStop[i];
            if (label != null && label.type() != QueryState.LabelType.INITIAL) {
                isolines.put(stops[i].id(), reconstructConnectionFromLabel(label));
            }
        }

        return isolines;
    }

    /**
     * Reconstructs connections from their labels at the target stops.
     *
     * @param targetLabels the labels at the target stops.
     * @return the connections, in the order of their labels.
     */
    List<Connection> reconstructConnections(List<QueryState.Label> targetLabels) {
        List<Connection> connections = new ArrayList<>(targetLabels.size());
        for (QueryState.Label label : targetLabels) {
            Connection connection = reconstructConnectionFromLabel(label);
            if (connection != null) {
                connections.add(connection);
            }
        }

        return connections;
    }

    /**
     * Reconstruct a connection by backtracking through labels and applying optimizations.
     *
     * @param finalLabel the label at the target stop.
     * @return the reconstructed connection, or null if no legs were found.
     */
    private @Nullable Connection reconstructConnectionFromLabel(QueryState.Label finalLabel) {
        // collect labels by backtracking via linked labels from target to source
        List<QueryState.Label> labels = collectLabels(finalLabel);

        // combine labels where possible to merge adjacent transfers and routes into optimized route legs
        maybeCombineFirstTwoLabels(labels);
        maybeCombineLastTwoLabels(labels);

        // reverse to chronological order for leg construction and timezone propagation, labels of arrival queries are
        // already in chronological order since the routing runs backwards in time
        if (timeType == TimeType.DEPARTURE) {
            Collections.reverse(labels);
        }

        // build the connection
        RaptorConnection connection = new RaptorConnection();
        for (int i = 0; i < labels.size(); i++) {
            RaptorLeg leg = createLeg(labels, i);
            connection.addLeg(leg);
        }

        // if the journey contains legs, finalize and initialize the connection
        if (!connection.getLegs().isEmpty()) {
            connection.initialize();
            return connection;
        }

        // no legs were found
        return null;
    }

    /**
     * Backtracks from a given label to the initial label to collect the sequence of labels. Staying on board between
     * two stops is no leg: the ride after it leaves from the stop of its label, and the ride before it ends at its
     * own.
     *
     * @param label the starting label, the target stop.
     * @return an ordered list of labels from target to source.
     */
    private List<QueryState.Label> collectLabels(QueryState.Label label) {
        ArrayList<QueryState.Label> labels = new ArrayList<>();
        while (label.type() != QueryState.LabelType.INITIAL) {
            assert label.previous() != null;
            if (label.type() != QueryState.LabelType.IN_SEAT) {
                labels.add(label);
            }
            label = label.previous();
        }

        return labels;
    }

    /**
     * Creates a single leg from the list of chronological labels at the given index. Handles timezone resolution logic
     * by looking at adjacent route legs. The leg of a ride depends on its label alone, so the connections that share
     * the label share the leg.
     *
     * @param chronologicalLabels the list of labels in chronological order.
     * @param index               the index of the current label to convert.
     * @return the constructed RaptorLeg.
     */
    private RaptorLeg createLeg(List<QueryState.Label> chronologicalLabels, int index) {
        QueryState.Label currentLabel = chronologicalLabels.get(index);
        if (currentLabel.type() != QueryState.LabelType.ROUTE) {
            return createLegOfLabel(chronologicalLabels, index);
        }

        RaptorLeg leg = rideLegs.get(currentLabel);
        if (leg == null) {
            leg = createLegOfLabel(chronologicalLabels, index);
            rideLegs.put(currentLabel, leg);
        }

        return leg;
    }

    private RaptorLeg createLegOfLabel(List<QueryState.Label> chronologicalLabels, int index) {
        QueryState.Label currentLabel = chronologicalLabels.get(index);
        LegContext context = extractLegContext(currentLabel);

        ZoneId departureZone;
        ZoneId arrivalZone;

        if (context.type == Leg.Type.ROUTE) {
            Route route = routes[currentLabel.routeOrTransferIdx()];
            // for routes, the agency timezone applies to both ends
            departureZone = route.zoneId();
            arrivalZone = route.zoneId();
        } else {
            // for walks, infer timezone from adjacent route legs
            departureZone = resolveTransferTimezone(chronologicalLabels, index, true);
            arrivalZone = resolveTransferTimezone(chronologicalLabels, index, false);

            // sync zones: if one end is specific and the other is default, adopt the specific one
            if (!departureZone.equals(defaultZoneId) && arrivalZone.equals(defaultZoneId)) {
                arrivalZone = departureZone;
            } else if (!arrivalZone.equals(defaultZoneId) && departureZone.equals(defaultZoneId)) {
                departureZone = arrivalZone;
            }
        }

        OffsetDateTime departureTime = DateTimeConverter.toOffsetDateTime(context.departureTimestamp, referenceDate,
                departureZone);
        OffsetDateTime arrivalTime = DateTimeConverter.toOffsetDateTime(context.arrivalTimestamp, referenceDate,
                arrivalZone);

        return new RaptorLeg(context.routeId, context.tripId, context.fromStopId, context.toStopId, departureTime,
                arrivalTime, context.type);
    }

    /**
     * Resolves the timezone for a transfer end by looking at adjacent legs.
     *
     * @param labels      the list of chronological labels.
     * @param index       the index of the current transfer label.
     * @param isDeparture true if resolving departure zone (look behind), false if arrival zone (look ahead).
     * @return the resolved ZoneId or the defaultZoneId.
     */
    private ZoneId resolveTransferTimezone(List<QueryState.Label> labels, int index, boolean isDeparture) {
        int adjacentIndex = isDeparture ? index - 1 : index + 1;

        if (adjacentIndex >= 0 && adjacentIndex < labels.size()) {
            QueryState.Label adjacentLabel = labels.get(adjacentIndex);
            if (adjacentLabel.type() == QueryState.LabelType.ROUTE) {
                return routes[adjacentLabel.routeOrTransferIdx()].zoneId();
            }
        }

        return defaultZoneId;
    }

    /**
     * Extracts raw data (IDs, timestamps, types) from a label based on the query TimeType.
     *
     * @param label the label to extract data from.
     * @return a LegContext containing the raw leg data.
     */
    private LegContext extractLegContext(QueryState.Label label) {
        assert label.previous() != null;
        String fromStopId;
        String toStopId;
        int departureTimestamp;
        int arrivalTimestamp;

        if (timeType == TimeType.DEPARTURE) {
            fromStopId = stops[label.previous().stopIdx()].id();
            toStopId = stops[label.stopIdx()].id();
            departureTimestamp = label.sourceTime();
            arrivalTimestamp = label.targetTime();
        } else {
            fromStopId = stops[label.stopIdx()].id();
            toStopId = stops[label.previous().stopIdx()].id();
            departureTimestamp = label.targetTime();
            arrivalTimestamp = label.sourceTime();
        }

        String routeId;
        String tripId = null;
        Leg.Type type;

        if (label.type() == QueryState.LabelType.ROUTE) {
            Route route = routes[label.routeOrTransferIdx()];
            routeId = route.id();
            tripId = route.tripIds()[label.tripOffset()];
            type = Leg.Type.ROUTE;
        } else {
            routeId = "transfer_" + fromStopId + "_" + toStopId;
            type = Leg.Type.WALK_TRANSFER;
        }

        return new LegContext(routeId, tripId, fromStopId, toStopId, departureTimestamp, arrivalTimestamp, type);
    }

    /**
     * Check if first two labels can be combined to one label to improve the target time. This is to catch an edge case
     * where a transfer overwrote the best time route label because the same stop transfer time was subtracted from the
     * walk time, this can be the case in local transit where stops are very close and can not be caught during routing,
     * as it is not always clear if a transfer is the final label of a route (especially in Isolines where no target
     * stop indices are provided).
     * <p>
     * The labels are combined to one label if the second label is a route and the last label is a transfer, the trip of
     * the second label can reach the target stop of the first label and the route time is better than the transfer time
     * to the target stop (either earlier arrival for time type DEPARTURE or later departure for time type ARRIVAL).
     * <p>
     * If the labels are combined, the first two labels are removed and the combined label is added to the list of
     * labels.
     *
     * @param labels the list of labels to check for combination.
     */
    private void maybeCombineFirstTwoLabels(List<QueryState.Label> labels) {
        maybeCombineLabels(labels, true);
    }

    /**
     * Check if last two labels can be combined to one label to improve the target time. This is because by default the
     * raptor algorithm will relax footpaths from the source stop at the earliest possible time (i.e. the given arrival
     * time or departure time), however, if the transfer reaches a nearby stop and the second leg (second last label) is
     * a route trip that could have also been entered at the source stop, it is possible that the overall travel time
     * can be reduced by combining the two labels. The earliest arrival time or latest departure time is not changed by
     * this operation, but the travel time is reduced. If the labels cannot be combined because the route trip does not
     * pass through the source stop, the transfer label is shifted in time that there is no idleTime between the
     * transfer and the route trip (see maybeShiftSourceTransferCloserToFirstRoute).
     * <p>
     * Example: if the departure time is set to 5 am at Stop A and a connection to stop C is queried, the algorithm will
     * relax footpaths from Stop A at 5 am and reach Stop B at 5:05 am. However, the earliest trip on the route
     * traveling from Stop A - B - C leaves at 9:00 am and arrives at C at 9:07. As a consequence, the arrival time for
     * the connection Transfer A (5:00 am) - B (5:05 am) - Route B (9:03 am) - C (9:07 am) is 9:07 am and the connection
     * Route A (9:00 am) - B (9:03 am) - C (9:07 am) is 9:07 am will be identical. However, the latter connection will
     * have travel time of 7 minutes, whereas the former connection will have a travel time of 3 hours and 7 minutes and
     * is therefore less convenient.
     * <p>
     * Over a time window, the trip has to leave the source stop in it (arrive at it in it, routing backward), as a
     * connection over a time window leaves in it: a search may walk from the source stop in the window to a trip that
     * calls at the source stop only after it, and the transfer label is shifted instead.
     *
     * @param labels the list of labels to check for combination.
     */
    private void maybeCombineLastTwoLabels(List<QueryState.Label> labels) {
        maybeCombineLabels(labels, false);
    }

    /**
     * Implementation for the two method above (maybeCombineFirstTwoLabels and maybeCombineLastTwoLabels). For more info
     * see the documentation of the two methods.
     *
     * @param labels     the list of labels to check for combination.
     * @param fromTarget if true, the first two labels are checked, if false, the last two labels (first two legs of
     *                   connection) are checked. Note the first two labels are the two labels closest to the target!
     */
    private void maybeCombineLabels(List<QueryState.Label> labels, boolean fromTarget) {
        if (labels.size() < 2) {
            return;
        }

        // define the indices of the labels to check (first two or last two)
        int transferLabelIndex = fromTarget ? 0 : labels.size() - 1;
        int routeLabelIndex = fromTarget ? 1 : labels.size() - 2;

        QueryState.Label transferLabel = labels.get(transferLabelIndex);
        QueryState.Label routeLabel = labels.get(routeLabelIndex);

        // check if the labels are of the correct type else they cannot be combined
        if (transferLabel.type() != QueryState.LabelType.TRANSFER || routeLabel.type() != QueryState.LabelType.ROUTE) {
            return;
        }

        int stopIdx;
        if (fromTarget) {
            stopIdx = transferLabel.stopIdx();
        } else {
            assert transferLabel.previous() != null;
            stopIdx = transferLabel.previous().stopIdx();
        }

        StopTime stopTime = getTripStopTimeForStopInTrip(stopIdx, routeLabel, fromTarget);

        // if stopTime is null, then the trip of the route label does not call at the stop on the side of the leg it would
        // replace, if stop time is not null, then check if the temporal order of the stop time and the route label is
        // correct (e.g. for time type departure the stop time departure must be before the route label target time),
        // and at the source stop that the trip leaves it in the time window of a range query
        if (stopTime == null || (fromTarget ? !canStopTimeBeTarget(stopTime, routeLabel, transferLabel,
                timeType) : !canStopTimeBeSource(stopTime, routeLabel, transferLabel, timeType) || !leavesInTimeWindow(
                stopIdx, stopTime))) {
            if (!fromTarget) {
                maybeShiftSourceTransferCloserToFirstRoute(labels, transferLabel, routeLabel, transferLabelIndex);
            }
            return;
        }

        boolean isDeparture = timeType == TimeType.DEPARTURE;
        int timeDirection = isDeparture ? 1 : -1;
        int routeTime = fromTarget ? (isDeparture ? stopTime.arrival() : stopTime.departure()) : (isDeparture ? stopTime.departure() : stopTime.arrival());

        // this is the best time achieved with the route / transfer combination
        int referenceTime = fromTarget ? timeDirection * transferLabel.targetTime() : timeDirection * transferLabel.sourceTime();

        // if the best time is not improved, then the labels should not be combined
        if (fromTarget ? (timeDirection * routeTime > referenceTime) : (timeDirection * routeTime < referenceTime)) {
            return;
        }

        // combine and replace labels
        if (fromTarget) {
            QueryState.Label combinedLabel = new QueryState.Label(routeLabel.sourceTime(), routeTime,
                    QueryState.LabelType.ROUTE, routeLabel.routeOrTransferIdx(), routeLabel.tripOffset(),
                    transferLabel.stopIdx(), routeLabel.previous());
            labels.removeFirst();
            labels.removeFirst();
            labels.addFirst(combinedLabel);
        } else {
            QueryState.Label combinedLabel = new QueryState.Label(routeTime, routeLabel.targetTime(),
                    QueryState.LabelType.ROUTE, routeLabel.routeOrTransferIdx(), routeLabel.tripOffset(),
                    routeLabel.stopIdx(), transferLabel.previous());
            labels.removeLast();
            labels.removeLast();
            labels.addLast(combinedLabel);
        }
    }

    /**
     * This method checks if there is idle time between the source transfer (note this method expects that is only
     * applied on source labels of type transfer) and the first route label. If there is idle time, i.e. the transfer
     * arrives/leaves not directly before/after the route departs/arrives, then the transfer label can be shifted to the
     * route label (shortening the travel time).
     *
     * @param labels             the list of all labels for the connection
     * @param transferLabel      the source transfer label
     * @param routeLabel         the following route label
     * @param transferLabelIndex the index of the transfer label in the list of labels (either last or first)
     */
    private void maybeShiftSourceTransferCloserToFirstRoute(List<QueryState.Label> labels,
                                                            QueryState.Label transferLabel, QueryState.Label routeLabel,
                                                            int transferLabelIndex) {
        // if there is idle time (a gap between the initial or final transfer and route) then the transfer label can
        // be shifted to the route label (shortening the travel time)
        int idleTime = routeLabel.sourceTime() - transferLabel.targetTime();
        if (idleTime != 0) {
            labels.set(transferLabelIndex,
                    new QueryState.Label(transferLabel.sourceTime() + idleTime, transferLabel.targetTime() + idleTime,
                            QueryState.LabelType.TRANSFER, transferLabel.routeOrTransferIdx(),
                            transferLabel.tripOffset(), transferLabel.stopIdx(), transferLabel.previous()));
        }
    }

    /**
     * Check if the stop time can be the source of the route target time. This is the case if the stop time departure is
     * before the route target time for departure time type and the stop time arrival is after the route target time for
     * arrival time type.
     *
     * @param stopTime      the stop time to check.
     * @param routeLabel    the second label of the connection (a route leg)
     * @param transferLabel the first label of the connection which may be replaced by the route (a transfer leg)
     * @param timeType      the time type (arrival or departure).
     * @return true if the stop time can be the source of the route target time, false otherwise.
     */
    private boolean canStopTimeBeSource(StopTime stopTime, QueryState.Label routeLabel, QueryState.Label transferLabel,
                                        TimeType timeType) {
        if (timeType == TimeType.DEPARTURE && stopTime.departure() <= routeLabel.targetTime() && stopTime.departure() >= transferLabel.sourceTime()) {
            return true;
        } else {
            return timeType == TimeType.ARRIVAL && stopTime.arrival() >= routeLabel.targetTime() && stopTime.arrival() <= transferLabel.sourceTime();
        }
    }

    /**
     * Check if a trip leaves a source stop at a stop time in the time window of a range query (arrives at it in the
     * window, routing backward), as every connection of a range query does; any time does for a query without one.
     *
     * @param sourceStopIdx the index of the source stop.
     * @param stopTime      the stop time of the trip at the source stop.
     * @return true if the trip leaves (arrives) in the time window or the query has none, false otherwise.
     */
    private boolean leavesInTimeWindow(int sourceStopIdx, StopTime stopTime) {
        Integer latestSourceTime = latestSourceTimes.get(sourceStopIdx);
        if (latestSourceTime == null) {
            return true;
        }
        int time = timeType == TimeType.DEPARTURE ? stopTime.departure() : stopTime.arrival();
        return timeDirection * time <= timeDirection * latestSourceTime;
    }

    /**
     * Check if the stop time can be the target of the route source time. This is the case if the stop time arrival is
     * after the route source time for departure time type and the stop time departure is before the route source time
     * for arrival time type.
     *
     * @param stopTime      the stop time to check.
     * @param routeLabel    second last label of the connection done by route
     * @param transferLabel last label of the connection which is a transfer
     * @param timeType      the time type (arrival or departure).
     * @return true if the stop time can be the target of the route source time, false otherwise.
     */
    private boolean canStopTimeBeTarget(StopTime stopTime, QueryState.Label routeLabel, QueryState.Label transferLabel,
                                        TimeType timeType) {
        if (timeType == TimeType.DEPARTURE && stopTime.arrival() >= routeLabel.sourceTime() && stopTime.arrival() <= transferLabel.targetTime()) {
            return true;
        } else {
            return timeType == TimeType.ARRIVAL && stopTime.departure() <= routeLabel.sourceTime() && stopTime.departure() >= transferLabel.targetTime();
        }
    }

    /**
     * Retrieve the stop time adjusted to UTC for a specific stop on the trip of a route label. The stop replaces one
     * end of the label's leg, so the trip has to call at it after the boarding stop if it replaces the alighting stop,
     * and before the alighting stop if it replaces the boarding stop. The times are those of the trip on the label's
     * day.
     *
     * @param stopIdx    the index of the stop.
     * @param routeLabel the route label whose trip is searched.
     * @param fromTarget if true, the stop replaces the end of the leg closest to the target.
     * @return the stop time adjusted to UTC, or null if the trip does not call at the stop on that side of the leg.
     */
    private @Nullable StopTime getTripStopTimeForStopInTrip(int stopIdx, QueryState.Label routeLabel,
                                                            boolean fromTarget) {
        assert routeLabel.previous() != null;
        boolean isDeparture = timeType == TimeType.DEPARTURE;
        // a label may be at a slot of trip transfers, which stands for its stop
        stopIdx = tripTransfers.stopOf(stopIdx);
        int boardingStopIdx = tripTransfers.stopOf(
                isDeparture ? routeLabel.previous().stopIdx() : routeLabel.stopIdx());
        int alightingStopIdx = tripTransfers.stopOf(
                isDeparture ? routeLabel.stopIdx() : routeLabel.previous().stopIdx());
        int boardingTime = isDeparture ? routeLabel.sourceTime() : routeLabel.targetTime();
        int alightingTime = isDeparture ? routeLabel.targetTime() : routeLabel.sourceTime();

        // most stops are not on the route at all, which is cheap to rule out
        int routeIdx = routeLabel.routeOrTransferIdx();
        if (findStopOffset(routeIdx, stopIdx, 0, 1) == -1) {
            return null;
        }

        Route route = routes[routeIdx];
        int[] stopTimes = routeTraversal.stopTimes(routeIdx);
        int firstRouteStopIdx = firstRouteStops[routeIdx];
        int numberOfStops = firstRouteStops[routeIdx + 1] - firstRouteStopIdx;
        // raw local times of the trip: the arrival at its first stop, followed by the departure, and so on
        int firstTripStopTimeIdx = route.firstStopTimeIdx() + 2 * routeLabel.tripOffset() * numberOfStops + 2;

        // find the stops the leg boards and alights at on the trip: the label's times are the trip's raw local times
        // shifted to the trip's day and UTC offset, which also tells apart the rounds of a trip passing a stop twice
        for (int boarding = 0; boarding < numberOfStops; boarding++) {
            if (routeStops[firstRouteStopIdx + boarding] != boardingStopIdx) {
                continue;
            }
            int timeOffset = boardingTime - stopTimes[firstTripStopTimeIdx + 2 * boarding + 1];
            if (!isServiceDayTimeOffset(timeOffset, route.zoneId())) {
                continue;
            }
            for (int alighting = boarding + 1; alighting < numberOfStops; alighting++) {
                boolean isAlightingStop = routeStops[firstRouteStopIdx + alighting] == alightingStopIdx;
                if (!isAlightingStop || stopTimes[firstTripStopTimeIdx + 2 * alighting] + timeOffset != alightingTime) {
                    continue;
                }

                // the stop replaces the alighting stop after boarding, or the boarding stop before alighting
                int stopOffset;
                if (fromTarget == isDeparture) {
                    stopOffset = findStopOffset(routeIdx, stopIdx, boarding + 1, 1);
                } else {
                    stopOffset = findStopOffset(routeIdx, stopIdx, alighting - 1, -1);
                }
                if (stopOffset == -1) {
                    return null;
                }

                // the trip has to set down passengers at a stop that replaces the alighting stop, and to pick them up
                // at one that replaces the boarding stop
                int routeStopIdx = firstRouteStopIdx + stopOffset;
                if (fromTarget == isDeparture ? !alightingAllowed[routeStopIdx] : !boardingAllowed[routeStopIdx]) {
                    return null;
                }

                int stopTimeIndex = firstTripStopTimeIdx + 2 * stopOffset;
                return new StopTime(stopTimes[stopTimeIndex] + timeOffset, stopTimes[stopTimeIndex + 1] + timeOffset);
            }
        }

        return null;
    }

    /**
     * Check if a time offset shifts raw local times to a day around the reference date, at the UTC offset of the time
     * zone on that day: the stop times of a trip running on that day are shifted by exactly this offset.
     *
     * @param timeOffset the time offset in seconds.
     * @param zoneId     the time zone of the trip.
     * @return true if the time offset is the one of a day, false otherwise.
     */
    private boolean isServiceDayTimeOffset(int timeOffset, ZoneId zoneId) {
        // the nearest day first: it is the trip's day unless the UTC offset tips the rounding
        long nearestDay = Math.round((double) timeOffset / SECONDS_IN_DAY);
        return isTimeOffsetOfDay(timeOffset, nearestDay, zoneId) || isTimeOffsetOfDay(timeOffset, nearestDay - 1,
                zoneId) || isTimeOffsetOfDay(timeOffset, nearestDay + 1, zoneId);
    }

    /**
     * Check if a time offset is the one of a day: the UTC offset of the time zone on that day, plus the day's distance
     * from the reference date.
     *
     * @param timeOffset the time offset in seconds.
     * @param day        the day, relative to the reference date.
     * @param zoneId     the time zone of the trip.
     * @return true if the time offset is the one of the day, false otherwise.
     */
    private boolean isTimeOffsetOfDay(int timeOffset, long day, ZoneId zoneId) {
        return timeOffset == DateTimeConverter.getLocalToUtcOffset(referenceDate.plusDays(day),
                zoneId) + day * SECONDS_IN_DAY;
    }

    /**
     * Find the next offset of a stop on a route, searching from an offset in the given direction.
     *
     * @param routeIdx the index of the route.
     * @param stopIdx  the index of the stop.
     * @param from     the offset on the route to start searching from.
     * @param step     1 to search forward, -1 to search backward.
     * @return the offset of the stop on the route, or -1 if the route does not pass the stop in that direction.
     */
    private int findStopOffset(int routeIdx, int stopIdx, int from, int step) {
        int firstRouteStopIdx = firstRouteStops[routeIdx];
        int numberOfStops = firstRouteStops[routeIdx + 1] - firstRouteStopIdx;
        for (int i = from; i >= 0 && i < numberOfStops; i += step) {
            if (routeStops[firstRouteStopIdx + i] == stopIdx) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Internal record to transport intermediate leg data before final construction.
     */
    private record LegContext(String routeId, @Nullable String tripId, String fromStopId, String toStopId,
                              int departureTimestamp, int arrivalTimestamp, Leg.Type type) {
    }
}