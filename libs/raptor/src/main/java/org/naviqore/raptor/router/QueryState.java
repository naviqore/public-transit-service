package org.naviqore.raptor.router;

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.naviqore.raptor.TimeType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.function.IntUnaryOperator;

/**
 * This object stores the current best labels and times of the RAPTOR routing algorithm for a query instance.
 * Additionally, it also stores information about marked stops for the current and last round.
 * <p>
 * A stop is reached on a trip, on foot or at the start of the query, and these arrivals serve differently: a trip can
 * be boarded after any of them, but only an arrival on a trip may be continued on foot, since a connection never walks
 * twice in a row. So a stop has two best arrivals: the best for boarding, compared by {@link #getComparableTime}, and
 * the best on a trip. An arrival on a trip that is too late for boarding can still be the one to walk on from.
 * <p>
 * A range query runs several passes and keeps the labels and times of one pass for the next (see {@link Query}). Its
 * best times are kept per round, as in the RAPTOR paper: the best time of a round is the best of that round and the
 * rounds before it, over all passes so far, and each round starts from the best times of the round before it in the
 * same pass. A label is then only better if no connection with as many trips or fewer was as good, which a single best
 * time over all rounds would not tell: a later pass may have needed more trips for it. A round takes over the best
 * times of the round before it only at the stops where these changed since it last did, so that a pass costs what it
 * improves, not the number of stops. A query of one pass needs no best times per round: its rounds only improve on the
 * rounds before them, so the best times of its current round are those of all its rounds, and all rounds share one
 * array.
 * <p>
 * A pass of an isoline range query limits the first trip of a journey (see {@link RouteScanner#setFirstTripLimit}), so
 * the labels that start a journey, at a source stop or after a walk from one, differ from all others: an earlier one
 * does not beat a later one, whose limit is later, nor an arrival that starts no journey, which has none. A stop then
 * keeps every label that starts a journey there, and besides the best of them the best arrival that starts none.
 * <p>
 * The marked stops are bit sets, which a round reads in the order of the stops by their set bits: a round marks few of
 * all stops, and a range query runs many rounds.
 */
final class QueryState {

    public final static int INFINITY = Integer.MAX_VALUE;
    public final static int NO_INDEX = -1;

    private final Stop[] stops;
    private final TimeType timeType;
    private final int minimumTransferDuration;
    private final int unreached;
    private final boolean bestTimesPerRound;

    // the labels per round and stop of the best arrival for boarding and of the best arrival on a trip, set in the
    // round that improved them
    private final List<@Nullable Label[]> bestLabelsPerRound = new ArrayList<>();
    private final List<@Nullable Label[]> bestTripLabelsPerRound = new ArrayList<>();
    // the best times per round and stop, of the round and the rounds before it: comparable for boarding, and of
    // arrivals on a trip
    private final List<int[]> bestTimes = new ArrayList<>();
    private final List<int[]> bestTripTimes = new ArrayList<>();
    // with best times per round: per round, the stops whose best times changed since the next round took them over
    private final List<BitSet> changedStopsPerRound = new ArrayList<>();
    // the stops whose best arrival on a trip the current round improved, to walk on from
    private final BitSet tripArrivalImprovedMask;
    private final List<List<Label>> startLabels = new ArrayList<>();
    private final List<int[]> bestTimesAfterStarts = new ArrayList<>();
    private final BitSet repeatedStartWalks = new BitSet();
    // the best times of the current round, comparable for boarding and of arrivals on a trip, at hand: every stop a
    // route passes and every walk reads them
    private int[] roundBestTimes;
    private int[] roundBestTripTimes;
    // under a limit of the first trip, the stops a journey starts at, each with a number: by stop that number, by
    // number the labels that start a journey there in the current pass, and by number and round the best time of the
    // arrivals that start none, comparable for boarding
    private int @Nullable [] startStopNumbers;
    // those stops, to tell fast that a stop is none of them, and the walks from the source stops that reach a stop at
    // the time of a start kept there, by the index of their transfer: the same in every pass
    private @Nullable BitSet startStops;
    private boolean firstTripLimited;
    // the best time at the target per round, of the round and the rounds before it
    private int[] bestTimesAtTarget = new int[0];
    // the marked stops for route scanning and footpath relaxing
    private BitSet markedStopsMaskThisRound;
    private BitSet markedStopsMaskNextRound;
    @Getter
    private int round;

    /**
     * @param stops                   the stops of the router.
     * @param timeType                the time type (arrival or departure).
     * @param minimumTransferDuration the minimum transfer duration of the query, in seconds.
     * @param bestTimesPerRound       whether to keep the best times per round, for a query of several passes.
     */
    QueryState(Stop[] stops, TimeType timeType, int minimumTransferDuration, boolean bestTimesPerRound) {
        this.stops = stops;
        this.timeType = timeType;
        this.minimumTransferDuration = minimumTransferDuration;
        this.unreached = timeType == TimeType.DEPARTURE ? INFINITY : -INFINITY;
        this.bestTimesPerRound = bestTimesPerRound;

        markedStopsMaskThisRound = new BitSet(stops.length);
        markedStopsMaskNextRound = new BitSet(stops.length);
        tripArrivalImprovedMask = new BitSet(stops.length);

        startPass(false);
    }

    /**
     * Starts a pass at round 0, without any marked stop, keeping the labels and best times of the passes before.
     *
     * @param firstTripLimited whether the pass limits the first trip of a journey.
     */
    void startPass(boolean firstTripLimited) {
        this.firstTripLimited = firstTripLimited;
        startLabels.forEach(List::clear);
        round = 0;
        markedStopsMaskThisRound.clear();
        markedStopsMaskNextRound.clear();
        tripArrivalImprovedMask.clear();
        ensureRoundExists();
        roundBestTimes = bestTimes.get(round);
        roundBestTripTimes = bestTripTimes.get(round);
    }

    /**
     * Adds a new round with empty labels and reset marked stop masks. With best times per round, the new round's best
     * times become the better of its own, of the passes before, and those of the round before it.
     */
    // round starts at 0 and only grows, so the round before the new one exists
    @SuppressWarnings("javabugs:S6466")
    void addNewRound() {
        // reset marked stop masks
        BitSet tmp = markedStopsMaskThisRound;
        markedStopsMaskThisRound = markedStopsMaskNextRound;
        markedStopsMaskNextRound = tmp;
        markedStopsMaskNextRound.clear();
        tripArrivalImprovedMask.clear();

        round++;
        ensureRoundExists();
        roundBestTimes = bestTimes.get(round);
        roundBestTripTimes = bestTripTimes.get(round);

        if (bestTimesPerRound) {
            takeBetterOfRoundBefore();
        }
        bestTimesAtTarget[round] = better(bestTimesAtTarget[round], bestTimesAtTarget[round - 1]);
    }

    private void ensureRoundExists() {
        if (round < bestLabelsPerRound.size()) {
            return;
        }

        bestLabelsPerRound.add(new Label[stops.length]);
        bestTripLabelsPerRound.add(new Label[stops.length]);
        if (round == 0) {
            bestTimes.add(unreachedTimes());
            bestTripTimes.add(unreachedTimes());
        } else if (bestTimesPerRound) {
            // a new round starts from the best times of the round before it, at every stop
            bestTimes.add(bestTimes.get(round - 1).clone());
            bestTripTimes.add(bestTripTimes.get(round - 1).clone());
            changedStopsPerRound.get(round - 1).clear();
        } else {
            // a query of one pass: the rounds share the best times, see the class comment
            bestTimes.add(bestTimes.getFirst());
            bestTripTimes.add(bestTripTimes.getFirst());
        }
        if (bestTimesPerRound) {
            changedStopsPerRound.add(new BitSet(stops.length));
        }
        bestTimesAtTarget = Arrays.copyOf(bestTimesAtTarget, round + 1);
        bestTimesAtTarget[round] = unreached;
    }

    private int[] unreachedTimes() {
        int[] times = new int[stops.length];
        Arrays.fill(times, unreached);
        return times;
    }

    /**
     * Takes over the best times of the round before the current one where they are better. They can only be better at
     * the stops where they changed since the current round last took them over: at every other stop, the current round
     * was as good then, and its best times only improve.
     */
    private void takeBetterOfRoundBefore() {
        int[] times = bestTimes.get(round);
        int[] timesBefore = bestTimes.get(round - 1);
        int[] tripTimes = bestTripTimes.get(round);
        int[] tripTimesBefore = bestTripTimes.get(round - 1);
        BitSet changedStops = changedStopsPerRound.get(round);
        BitSet changedStopsBefore = changedStopsPerRound.get(round - 1);
        for (int stopIdx = changedStopsBefore.nextSetBit(0); stopIdx >= 0; stopIdx = changedStopsBefore.nextSetBit(
                stopIdx + 1)) {
            int time = better(times[stopIdx], timesBefore[stopIdx]);
            int tripTime = better(tripTimes[stopIdx], tripTimesBefore[stopIdx]);
            if (time != times[stopIdx] || tripTime != tripTimes[stopIdx]) {
                times[stopIdx] = time;
                tripTimes[stopIdx] = tripTime;
                changedStops.set(stopIdx);
            }
        }
        changedStopsBefore.clear();
    }

    private int better(int time, int otherTime) {
        return timeType == TimeType.DEPARTURE ? Math.min(time, otherTime) : Math.max(time, otherTime);
    }

    /**
     * Retrieves the label for a stop at a given round.
     *
     * @param round   the round to get the label from.
     * @param stopIdx the index of the stop to retrieve the label for.
     * @return the label for the stop in the specified round, or null if not present.
     */
    @Nullable Label getLabel(int round, int stopIdx) {
        return bestLabelsPerRound.get(round)[stopIdx];
    }

    /**
     * Sets a new label for a stop and round.
     */
    void setLabel(int round, int stopIdx, @Nullable Label label) {
        bestLabelsPerRound.get(round)[stopIdx] = label;
        // the rounds after the first hold only labels that start no journey
        if (startStopNumbers != null && startStops != null && round > 0 && label != null && startStops.get(stopIdx)) {
            int number = startStopNumbers[stopIdx];
            int[] times = bestTimesAfterStarts.get(number);
            if (round >= times.length) {
                int length = times.length;
                times = Arrays.copyOf(times, round + 1);
                Arrays.fill(times, length, times.length, unreached);
                bestTimesAfterStarts.set(number, times);
            }
            times[round] = better(times[round], getComparableTime(label));
        }
    }

    /**
     * Whether the current pass limits the first trip of a journey.
     */
    boolean isFirstTripLimited() {
        return firstTripLimited;
    }

    /**
     * Whether a stop keeps a label that starts a journey at a time in the current pass: under a limit of the first
     * trip, unless it has one at that time, whose limit is the same.
     */
    boolean keepsStartLabel(int stopIdx, int time) {
        if (!firstTripLimited) {
            return false;
        }
        for (Label label : getStartLabels(stopIdx)) {
            if (label.targetTime() == time) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether a walk from a source stop is known to reach its stop at the time of a start kept there, see
     * {@link #setRepeatedStartWalk}.
     *
     * @param transferIdx the index of the transfer of the walk.
     */
    boolean isRepeatedStartWalk(int transferIdx) {
        return repeatedStartWalks.get(transferIdx);
    }

    /**
     * Remembers that a walk from a source stop reaches its stop at the time of a start kept there, which the stop does
     * not keep: the passes shift all starts alike, so it does in every pass.
     *
     * @param transferIdx the index of the transfer of the walk.
     */
    void setRepeatedStartWalk(int transferIdx) {
        repeatedStartWalks.set(transferIdx);
    }

    /**
     * Adds a label that starts a journey in the current pass, if its stop keeps it, see {@link #keepsStartLabel}.
     */
    void addStartLabel(Label label) {
        int stopIdx = label.stopIdx();
        if (!keepsStartLabel(stopIdx, label.targetTime())) {
            return;
        }
        if (startStopNumbers == null || startStops == null) {
            startStopNumbers = new int[stops.length];
            Arrays.fill(startStopNumbers, NO_INDEX);
            startStops = new BitSet(stops.length);
        }
        if (startStopNumbers[stopIdx] == NO_INDEX) {
            startStops.set(stopIdx);
            startStopNumbers[stopIdx] = startLabels.size();
            startLabels.add(new ArrayList<>(1));
            bestTimesAfterStarts.add(new int[0]);
        }
        List<Label> labels = startLabels.get(startStopNumbers[stopIdx]);
        int i = labels.size();
        while (i > 0 && better(label.targetTime(), labels.get(i - 1).targetTime()) != labels.get(i - 1).targetTime()) {
            i--;
        }
        labels.add(i, label);
    }

    /**
     * Gets the labels that start a journey at a stop in the current pass, the earliest first (the latest, routing
     * backward).
     */
    List<Label> getStartLabels(int stopIdx) {
        if (startStopNumbers == null || startStopNumbers[stopIdx] == NO_INDEX) {
            return List.of();
        }
        return startLabels.get(startStopNumbers[stopIdx]);
    }

    /**
     * Gets the initial label of a source stop in the current pass, if the stop keeps it, or null.
     */
    @Nullable Label getOwnStartLabel(int stopIdx) {
        for (Label label : getStartLabels(stopIdx)) {
            if (label.type() == LabelType.INITIAL) {
                return label;
            }
        }
        return null;
    }

    /**
     * Whether an arrival that starts no journey is the best of its kind at a stop a journey starts at under a limit of
     * the first trip, up to the current round: it is then of use even if a start there is as good, since it may catch a
     * trip leaving after the limit of the start.
     *
     * @param comparableTime the time of the arrival, see {@link #getComparableTime(Label)}.
     */
    boolean isBestAfterStarts(int stopIdx, int comparableTime) {
        if (startStopNumbers == null || startStops == null || !startStops.get(stopIdx)) {
            return false;
        }
        int[] times = bestTimesAfterStarts.get(startStopNumbers[stopIdx]);
        for (int i = 1; i < times.length && i <= round; i++) {
            if (timeType == TimeType.DEPARTURE ? times[i] <= comparableTime : times[i] >= comparableTime) {
                return false;
            }
        }
        return true;
    }

    /**
     * Retrieves the label of the best arrival on a trip at a stop, if the round improved it.
     *
     * @param round   the round to get the label from.
     * @param stopIdx the index of the stop.
     * @return the label, or null if the round did not improve the best arrival on a trip at the stop.
     */
    @Nullable Label getTripLabel(int round, int stopIdx) {
        return bestTripLabelsPerRound.get(round)[stopIdx];
    }

    /**
     * Sets the label of a new best arrival on a trip at a stop in the current round, and its time as the best arrival
     * on a trip at the stop.
     *
     * @param stopIdx the index of the stop.
     * @param label   the label of the arrival on a trip.
     */
    void setTripLabel(int stopIdx, Label label) {
        bestTripLabelsPerRound.get(round)[stopIdx] = label;
        roundBestTripTimes[stopIdx] = label.targetTime();
        tripArrivalImprovedMask.set(stopIdx);
        if (bestTimesPerRound) {
            changedStopsPerRound.get(round).set(stopIdx);
        }
    }

    /**
     * Removes the label of the best arrival on a trip at a stop in a round, which is no longer of use.
     */
    void removeTripLabel(int round, int stopIdx) {
        bestTripLabelsPerRound.get(round)[stopIdx] = null;
    }

    /**
     * Get the best time of a stop for comparison in the current round. The comparison of arrival/departures requires
     * that the same stop transfer time is subtracted (departure) or added (arrival) to the actual target time, so that
     * the comparison is correct with route target times, see {@link #getComparableTime(Label)}.
     */
    int getComparableBestTime(int stopIdx) {
        return roundBestTimes[stopIdx];
    }

    /**
     * Set the best time for a stop in the current round, comparable for boarding.
     */
    void setBestTime(int stopIdx, int time) {
        roundBestTimes[stopIdx] = time;
        if (bestTimesPerRound) {
            changedStopsPerRound.get(round).set(stopIdx);
        }
    }

    /**
     * Gets the time a label reaches its stop at, as compared for boarding a trip there. After an arrival on a trip, the
     * next trip can be boarded once the same stop transfer time has passed, at least the minimum transfer duration of
     * the query; after an arrival on foot or at the start of the query, right away. So an arrival on a trip compares at
     * its time, and any other at its time less (routing backward: plus) the time a transfer at the stop takes.
     *
     * @param label the label.
     * @return the time to compare the label by.
     */
    int getComparableTime(Label label) {
        return getComparableTime(label.stopIdx(), label.targetTime(), label.type());
    }

    /**
     * Gets the time an arrival of a type at a stop is compared at for boarding a trip there, see
     * {@link #getComparableTime(Label)}.
     */
    int getComparableTime(int stopIdx, int time, LabelType type) {
        if (type == LabelType.ROUTE) {
            return time;
        }

        int transferTime = Math.max(stops[stopIdx].sameStopTransferTime(), minimumTransferDuration);
        return timeType == TimeType.DEPARTURE ? time - transferTime : time + transferTime;
    }

    /**
     * Get the best arrival on a trip at a stop in the current round.
     */
    int getBestTripTime(int stopIdx) {
        return roundBestTripTimes[stopIdx];
    }

    /**
     * Gets the best time at the target in the current round: the earliest arrival (latest departure) of the connections
     * found with as many trips or fewer.
     */
    int getBestTimeAtTarget() {
        return bestTimesAtTarget[round];
    }

    /**
     * Sets the best time at the target in the current round.
     */
    void setBestTimeAtTarget(int time) {
        bestTimesAtTarget[round] = time;
    }

    /**
     * Gets the label of the earliest arrival (latest departure) at each stop, on a trip, on foot or at the start, of
     * all rounds, the arrivals in the slots of trip transfers included in their stops. Of equally early arrivals, the
     * one of the lowest round is kept, which takes the fewest trips, and in a round the one on a trip, which needs no
     * walk at the end.
     *
     * @param numberOfStops the number of stops, which the slots follow.
     * @param stopOf        the stop of a stop or slot.
     * @return the label per stop, null for a stop not reached.
     */
    @Nullable Label[] getEarliestArrivalLabels(int numberOfStops, IntUnaryOperator stopOf) {
        @Nullable Label[] earliestArrivals = new Label[numberOfStops];
        for (int i = 0; i < bestLabelsPerRound.size(); i++) {
            @Nullable Label[] tripLabels = bestTripLabelsPerRound.get(i);
            @Nullable Label[] labels = bestLabelsPerRound.get(i);
            for (int idx = 0; idx < stops.length; idx++) {
                int stopIdx = idx < numberOfStops ? idx : stopOf.applyAsInt(idx);
                earliestArrivals[stopIdx] = earlier(earliestArrivals[stopIdx], tripLabels[idx]);
                earliestArrivals[stopIdx] = earlier(earliestArrivals[stopIdx], labels[idx]);
            }
        }

        return earliestArrivals;
    }

    /**
     * Of two labels, the one arriving earlier (departing later), or the first of equally good ones.
     */
    @Nullable Label earlier(@Nullable Label label, @Nullable Label otherLabel) {
        if (label == null) {
            return otherLabel;
        }
        if (otherLabel == null) {
            return label;
        }

        int time = label.targetTime();
        int otherTime = otherLabel.targetTime();
        boolean otherIsEarlier = timeType == TimeType.DEPARTURE ? otherTime < time : otherTime > time;
        return otherIsEarlier ? otherLabel : label;
    }

    /**
     * Checks if the stop was marked in the current round.
     *
     * @param stopIdx the index of the stop to check.
     * @return true if the stop was marked in this round, false otherwise.
     */
    boolean isMarkedThisRound(int stopIdx) {
        return markedStopsMaskThisRound.get(stopIdx);
    }

    /**
     * Checks if the stop has been marked for the next round.
     *
     * @param stopIdx the index of the stop to check.
     * @return true if the stop is marked for the next round, false otherwise.
     */
    boolean isMarkedNextRound(int stopIdx) {
        return markedStopsMaskNextRound.get(stopIdx);
    }

    /**
     * Checks if the current round improved the best arrival on a trip at the stop.
     *
     * @param stopIdx the index of the stop to check.
     * @return true if the stop was reached on a trip earlier (later, routing backward) than before.
     */
    boolean isTripArrivalImproved(int stopIdx) {
        return tripArrivalImprovedMask.get(stopIdx);
    }

    /**
     * Marks the stop for the next round.
     *
     * @param stopIdx the index of the stop to mark.
     */
    void mark(int stopIdx) {
        markedStopsMaskNextRound.set(stopIdx);
    }

    /**
     * Unmarks the stop for the next round.
     *
     * @param stopIdx the index of the stop to unmark.
     */
    void unmark(int stopIdx) {
        markedStopsMaskNextRound.clear(stopIdx);
    }

    /**
     * Checks if any stops have been marked for the next round.
     */
    boolean hasMarkedStops() {
        return !markedStopsMaskNextRound.isEmpty();
    }

    /**
     * Gets the next stop marked in the current round, in the order of the stops.
     *
     * @param fromStopIdx the index of the stop to look from, inclusive.
     * @return the index of the stop, or -1 if no stop from there on is marked.
     */
    int nextStopMarkedThisRound(int fromStopIdx) {
        return markedStopsMaskThisRound.nextSetBit(fromStopIdx);
    }

    /**
     * Gets the next stop marked for the next round, in the order of the stops.
     *
     * @param fromStopIdx the index of the stop to look from, inclusive.
     * @return the index of the stop, or -1 if no stop from there on is marked.
     */
    int nextStopMarkedNextRound(int fromStopIdx) {
        return markedStopsMaskNextRound.nextSetBit(fromStopIdx);
    }

    /**
     * Gets the next stop whose best arrival on a trip the current round improved, in the order of the stops.
     *
     * @param fromStopIdx the index of the stop to look from, inclusive.
     * @return the index of the stop, or -1 if there is none from there on.
     */
    int nextStopWithTripArrivalImproved(int fromStopIdx) {
        return tripArrivalImprovedMask.nextSetBit(fromStopIdx);
    }

    /**
     * Arrival type of the label.
     */
    enum LabelType {

        /**
         * First label in the connection, so there is no previous label set.
         */
        INITIAL,
        /**
         * A route label uses a public transit trip in the network.
         */
        ROUTE,
        /**
         * Uses a transfer between stops (not a same stop transfer).
         */
        TRANSFER,
        /**
         * Stays on board between two stops, as the vehicle continues as another trip from a stop of its own: no leg,
         * but the stop the next trip leaves from.
         */
        IN_SEAT

    }

    /**
     * A label is a part of a connection in the same mode (PT or walk).
     *
     * @param sourceTime         the source time of the label in seconds after midnight.
     * @param targetTime         the target time of the label in seconds after midnight.
     * @param type               the type of the label, can be INITIAL, ROUTE, TRANSFER or IN_SEAT.
     * @param routeOrTransferIdx the index of the route or of the transfer, see arrival type (or NO_INDEX).
     * @param tripOffset         the trip offset on the current route (or NO_INDEX).
     * @param stopIdx            the target stop of the label.
     * @param previous           the previous label, null if it is the initial label.
     */
    record Label(int sourceTime, int targetTime, LabelType type, int routeOrTransferIdx, int tripOffset, int stopIdx,
                 @Nullable Label previous) {
    }
}
