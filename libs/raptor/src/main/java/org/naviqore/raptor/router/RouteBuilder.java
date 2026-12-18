package org.naviqore.raptor.router;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.time.*;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneOffsetTransitionRule;
import java.time.zone.ZoneRules;
import java.util.*;

/**
 * Builds route containers that hold valid trips for a given route.
 * <p>
 * The builder ensures that:
 * <ul>
 *     <li>All trips of a route have the same stop sequence.</li>
 *     <li>Each stop time of a trip has a departure time that is temporally after the previous stop time's arrival time.</li>
 *     <li>In the final route containers, all trips are sorted according to their departure time.</li>
 *     <li>No trip of a route container overtakes another: RAPTOR takes the first trip it can catch at a stop and stays
 *     on it, so a route whose trips overtake one another is held in several route containers. Nor does one overtake
 *     another that runs a day earlier, as a trip after midnight of one service day may a trip of the next.</li>
 *     <li>The trips of a route container let passengers board and alight at the same stops, so that RAPTOR, which
 *     takes the first trip it can catch, never takes one that passengers cannot board or leave there.</li>
 * </ul>
 */
@Slf4j
class RouteBuilder {

    static final byte BOARDING = 1;
    static final byte ALIGHTING = 2;
    private static final int SECONDS_IN_DAY = 86400;

    private final String routeId;
    @Getter
    private final ZoneId zoneId;
    private final Map<Integer, String> stopSequence = new HashMap<>();
    private final Map<String, StopTime[]> trips = new HashMap<>();
    // where passengers can board and alight on the trips that restrict it, see access(int)
    private final Map<String, byte[]> tripAccess = new HashMap<>();

    RouteBuilder(String routeId, ZoneId zoneId, List<String> stopIds) {
        this.routeId = routeId;
        this.zoneId = zoneId;
        for (int i = 0; i < stopIds.size(); i++) {
            stopSequence.put(i, stopIds.get(i));
        }
    }

    /**
     * Compares the stop times of two trips by the departure at the first stop, then by the times at the following
     * stops, so that of two trips departing together, the one that is faster comes first and is not overtaken.
     */
    private static int compareStopTimes(StopTime[] stopTimes, StopTime[] otherStopTimes) {
        int comparison = Integer.compare(stopTimes[0].departure(), otherStopTimes[0].departure());
        for (int position = 1; comparison == 0 && position < stopTimes.length; position++) {
            comparison = Integer.compare(stopTimes[position].arrival(), otherStopTimes[position].arrival());
            if (comparison == 0) {
                comparison = Integer.compare(stopTimes[position].departure(), otherStopTimes[position].departure());
            }
        }

        return comparison;
    }

    /**
     * Checks if a trip overtakes an earlier trip, i.e. departs from or arrives at any stop earlier than it. Only the
     * times RAPTOR routes with count: the departures from all stops but the last and the arrivals at all stops but the
     * first.
     */
    private static boolean overtakes(StopTime[] stopTimes, StopTime[] earlierStopTimes) {
        return overtakes(stopTimes, 0, earlierStopTimes);
    }

    /**
     * Checks if a trip overtakes an earlier trip when it runs a number of seconds later than its times say, see
     * {@link #overtakes(StopTime[], StopTime[])}.
     */
    private static boolean overtakes(StopTime[] stopTimes, int shift, StopTime[] earlierStopTimes) {
        int lastPosition = stopTimes.length - 1;
        for (int position = 0; position <= lastPosition; position++) {
            StopTime stopTime = stopTimes[position];
            StopTime earlierStopTime = earlierStopTimes[position];
            if (position < lastPosition && stopTime.departure() + shift < earlierStopTime.departure()) {
                return true;
            }
            if (position > 0 && stopTime.arrival() + shift < earlierStopTime.arrival()) {
                return true;
            }
        }

        return false;
    }

    /**
     * Checks if a trip that runs a number of seconds later than its times say is earlier than another trip at every
     * stop, by the times RAPTOR routes with, see {@link #overtakes(StopTime[], StopTime[])}.
     */
    private static boolean isBeforeAtEveryStop(StopTime[] stopTimes, int shift, StopTime[] laterStopTimes) {
        int lastPosition = stopTimes.length - 1;
        for (int position = 0; position <= lastPosition; position++) {
            StopTime stopTime = stopTimes[position];
            StopTime laterStopTime = laterStopTimes[position];
            if (position < lastPosition && stopTime.departure() + shift >= laterStopTime.departure()) {
                return false;
            }
            if (position > 0 && stopTime.arrival() + shift >= laterStopTime.arrival()) {
                return false;
            }
        }

        return true;
    }

    /**
     * Checks if a trip keeps its order with the trips of a route container when these run on a later service day, as a
     * trip after midnight of one service day runs among the first trips of the next. RAPTOR looks for the first trip it
     * can catch on every day it scans, and of trips of two days that leave a stop together it takes the one of the
     * earlier day (routing backward, of trips arriving together the one of the later day). So a trip of a later day is
     * either before the trip at every stop, or at none.
     * <p>
     * A later service day is not always whole days later: the router gives the stop times of a day their true time, so
     * the day of a change of time begins as much less or more than a day after the one before as the clocks are set by,
     * see {@link #dayLengths}. The order has to hold for each of these distances, or the trips are out of order in the
     * night of a change.
     * <p>
     * The trips of the container are in their order, on a later day too: those before the trip at every stop come
     * first, and the first one that is not must be before it at none, as must then the trips after it.
     *
     * @param stopTimes    the stop times of the trip, which no trip of the container is after on the same day.
     * @param earlierTrips the stop times of the trips of the container, in their order.
     * @param dayLengths   the seconds a service day of the zone can begin after the one before, in ascending order.
     */
    private static boolean keepsOrderOverDays(StopTime[] stopTimes, Collection<StopTime[]> earlierTrips,
                                              int[] dayLengths) {
        // a trip of a single stop goes nowhere and is never boarded: none of its times counts, so every trip of any
        // later day would be before it at every stop, and the days below would never end
        if (stopTimes.length < 2) {
            return true;
        }

        // later by a day of each length, then by whole days more: the distances of two service days in ascending order
        for (int i = 0; ; i++) {
            int shift = dayLengths[i % dayLengths.length] + i / dayLengths.length * SECONDS_IN_DAY;
            boolean anyBefore = false;
            for (StopTime[] earlierStopTimes : earlierTrips) {
                if (!isBeforeAtEveryStop(earlierStopTimes, shift, stopTimes)) {
                    if (overtakes(earlierStopTimes, shift, stopTimes)) {
                        return false;
                    }
                    break;
                }
                anyBefore = true;
            }

            // no trip is before the trip a longer time later
            if (!anyBefore) {
                return true;
            }
        }
    }

    /**
     * Gets the seconds a service day of a zone can begin after the one before, in ascending order: a day, and a day
     * less or more the amount of each change of time in the rules of the zone and between the first and the last
     * service day. GTFS counts the times of a service day from twelve hours before its noon, so in Zurich the day
     * daylight saving time starts begins 23 hours after the day before, and the day it ends 25 hours. A zone without
     * changes of time has days of 24 hours only. A change a zone makes once, or by another calendar as Morocco does by
     * Ramadan, has no rule and counts only between the service days.
     *
     * @param firstServiceDay the first service day of the trips, or null if not known: then only the rules count.
     * @param lastServiceDay  the last service day of the trips, or null if not known.
     */
    static int[] dayLengths(ZoneId zoneId, @Nullable LocalDate firstServiceDay, @Nullable LocalDate lastServiceDay) {
        ZoneRules rules = zoneId.getRules();
        SortedSet<Integer> dayLengths = new TreeSet<>(List.of(SECONDS_IN_DAY));
        for (ZoneOffsetTransitionRule rule : rules.getTransitionRules()) {
            dayLengths.add(dayLength(rule.getOffsetBefore(), rule.getOffsetAfter()));
        }

        // a change between the noons of two service days sets how much later the second begins; beyond the changes the
        // zone lists, its rules apply
        if (firstServiceDay != null && lastServiceDay != null) {
            Instant firstNoon = firstServiceDay.atTime(LocalTime.NOON).atZone(zoneId).toInstant();
            Instant lastNoon = lastServiceDay.atTime(LocalTime.NOON).atZone(zoneId).toInstant();
            for (ZoneOffsetTransition transition : rules.getTransitions()) {
                Instant instant = transition.getInstant();
                if (instant.isAfter(firstNoon) && !instant.isAfter(lastNoon)) {
                    dayLengths.add(dayLength(transition.getOffsetBefore(), transition.getOffsetAfter()));
                }
            }
        }

        return dayLengths.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * Gets the seconds a service day begins after the one before when the clocks change in between.
     */
    private static int dayLength(ZoneOffset offsetBefore, ZoneOffset offsetAfter) {
        return SECONDS_IN_DAY + offsetBefore.getTotalSeconds() - offsetAfter.getTotalSeconds();
    }

    /**
     * Encodes whether passengers can board and alight, in the bits {@link #BOARDING} and {@link #ALIGHTING}.
     */
    static byte access(boolean boarding, boolean alighting) {
        return (byte) ((boarding ? BOARDING : 0) | (alighting ? ALIGHTING : 0));
    }

    private static byte[] allAccess(int numberOfStops) {
        byte[] access = new byte[numberOfStops];
        Arrays.fill(access, access(true, true));
        return access;
    }

    void addTrip(String tripId) {
        log.debug("Adding trip: id={} routeId={}", tripId, routeId);
        if (trips.containsKey(tripId)) {
            throw new IllegalArgumentException("Trip " + tripId + " already exists.");
        }
        trips.put(tripId, new StopTime[stopSequence.size()]);
    }

    void addStopTime(String tripId, int position, String stopId, StopTime stopTime) {
        addStopTime(tripId, position, stopId, stopTime, true, true);
    }

    void addStopTime(String tripId, int position, String stopId, StopTime stopTime, boolean boarding,
                     boolean alighting) {
        log.debug("Adding stop time: tripId={}, position={}, stopId={}, stopTime={}", tripId, position, stopId,
                stopTime);

        if (position < 0 || position >= stopSequence.size()) {
            throw new IllegalArgumentException(
                    "Position " + position + " is out of bounds [0, " + stopSequence.size() + ").");
        }

        StopTime[] stopTimes = trips.get(tripId);
        if (stopTimes == null) {
            throw new IllegalArgumentException("Trip " + tripId + " does not exist.");
        }

        if (!stopId.equals(stopSequence.get(position))) {
            throw new IllegalArgumentException("Stop " + stopId + " does not match stop " + stopSequence.get(
                    position) + " at position " + position + ".");
        }

        if (stopTimes[position] != null) {
            throw new IllegalArgumentException("Stop time for stop " + stopId + " already exists.");
        }

        if (position > 0) {
            StopTime previousStopTime = stopTimes[position - 1];
            if (previousStopTime != null && previousStopTime.departure() > stopTime.arrival()) {
                throw new IllegalArgumentException(
                        "Departure time at previous stop is greater than arrival time at current stop.");
            }
        }

        if (position < stopTimes.length - 1) {
            StopTime nextStopTime = stopTimes[position + 1];
            if (nextStopTime != null && stopTime.departure() > nextStopTime.arrival()) {
                throw new IllegalArgumentException(
                        "Departure time at current stop is greater than arrival time at next stop.");
            }
        }

        stopTimes[position] = stopTime;

        // boarding at the last stop and alighting at the first never happen, so they do not set trips apart
        boolean boardingMatters = position < stopSequence.size() - 1;
        boolean alightingMatters = position > 0;
        if ((boardingMatters && !boarding) || (alightingMatters && !alighting)) {
            byte[] access = tripAccess.computeIfAbsent(tripId, _ -> allAccess(stopSequence.size()));
            access[position] = access(boarding || !boardingMatters, alighting || !alightingMatters);
        }
    }

    private void validate() {
        for (Map.Entry<String, StopTime[]> trip : trips.entrySet()) {
            StopTime[] stopTimes = trip.getValue();
            for (Map.Entry<Integer, String> stop : stopSequence.entrySet()) {
                // ensure all stop times are set and therefore all trips must have the same stops
                if (stopTimes[stop.getKey()] == null) {
                    throw new IllegalStateException(
                            "Stop time at stop " + stop.getKey() + " on trip " + trip.getKey() + " not set.");
                }
            }
        }
    }

    /**
     * Builds the route containers of the route: one, or several if trips of the route overtake one another or let
     * passengers board and alight at other stops. Each trip joins the first container of its boarding and alighting
     * whose last trip it does not overtake, so the trips of a container are in the same order at every stop, and whose
     * trips of a later day it keeps its order with, see {@link #keepsOrderOverDays}.
     *
     * @param dayLengths the seconds a service day of the zone can begin after the one before, see {@link #dayLengths}.
     */
    List<RouteContainer> build(int[] dayLengths) {
        log.debug("Validating and building route {}", routeId);
        validate();

        // sort trips by the departure time of the first stop, trips departing together by their following times, and
        // trips with the same times by id
        List<Map.Entry<String, StopTime[]>> sortedEntries = new ArrayList<>(trips.entrySet());
        sortedEntries.sort(Map.Entry.<String, StopTime[]>comparingByValue(RouteBuilder::compareStopTimes)
                .thenComparing(Map.Entry.comparingByKey()));

        // populate the trips of each container in the same order as sortedEntries, LinkedHashMap stores insertion order
        byte[] allAccess = allAccess(stopSequence.size());
        List<byte[]> containerAccess = new ArrayList<>();
        List<LinkedHashMap<String, StopTime[]>> containerTrips = new ArrayList<>();
        for (Map.Entry<String, StopTime[]> entry : sortedEntries) {
            byte[] access = tripAccess.getOrDefault(entry.getKey(), allAccess);
            LinkedHashMap<String, StopTime[]> sortedTrips = null;
            for (int i = 0; i < containerTrips.size(); i++) {
                LinkedHashMap<String, StopTime[]> candidate = containerTrips.get(i);
                boolean sameAccess = Arrays.equals(access, containerAccess.get(i));
                boolean inOrder = sameAccess && !overtakes(entry.getValue(), candidate.lastEntry().getValue());
                if (inOrder && keepsOrderOverDays(entry.getValue(), candidate.values(), dayLengths)) {
                    sortedTrips = candidate;
                    break;
                }
            }

            if (sortedTrips == null) {
                sortedTrips = new LinkedHashMap<>();
                containerTrips.add(sortedTrips);
                containerAccess.add(access);
            }

            sortedTrips.put(entry.getKey(), entry.getValue());
        }

        if (containerTrips.size() > 1) {
            log.debug(
                    "Route {} has trips overtaking one another or boarding and alighting at other stops, split into " + "{} route containers",
                    routeId, containerTrips.size());
        }

        List<RouteContainer> containers = new ArrayList<>(containerTrips.size());
        for (int i = 0; i < containerTrips.size(); i++) {
            containers.add(
                    new RouteContainer(routeId, zoneId, stopSequence, containerTrips.get(i), containerAccess.get(i)));
        }

        return containers;
    }

    /**
     * The trips of a route that share a container, and where passengers can board and alight on them.
     *
     * @param access per stop of the route, whether passengers can board and alight there, see
     *               {@link RouteBuilder#access(boolean, boolean)}.
     */
    record RouteContainer(String id, ZoneId zoneId, Map<Integer, String> stopSequence,
                          LinkedHashMap<String, StopTime[]> trips,
                          byte[] access) implements Comparable<RouteContainer> {

        /**
         * Orders route containers by the departure of their first trip, then by id, and the containers of a route by
         * the id of their first trip, which no other container of the route holds.
         */
        private static final Comparator<RouteContainer> ORDER = Comparator.comparingInt(RouteContainer::firstDeparture)
                .thenComparing(RouteContainer::id)
                .thenComparing(RouteContainer::firstTripId);

        @Override
        public int compareTo(@NonNull RouteContainer o) {
            return ORDER.compare(this, o);
        }

        private int firstDeparture() {
            return trips.firstEntry().getValue()[0].departure();
        }

        private String firstTripId() {
            return trips.firstEntry().getKey();
        }

        boolean boarding(int position) {
            return (access[position] & BOARDING) != 0;
        }

        boolean alighting(int position) {
            return (access[position] & ALIGHTING) != 0;
        }

    }
}


