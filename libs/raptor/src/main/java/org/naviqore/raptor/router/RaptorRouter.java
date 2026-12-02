package org.naviqore.raptor.router;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.naviqore.raptor.Connection;
import org.naviqore.raptor.QueryConfig;
import org.naviqore.raptor.RaptorAlgorithm;
import org.naviqore.raptor.TimeType;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * RAPTOR algorithm implementation
 */
@Slf4j
public class RaptorRouter implements RaptorAlgorithm, RaptorData {

    @Getter
    private final Lookup lookup;

    @Getter
    private final StopContext stopContext;

    @Getter
    private final RouteTraversal routeTraversal;

    @Getter
    private final StopTimeProvider stopTimeProvider;

    @Getter
    private final TripTransfers tripTransfers;

    private final RaptorConfig config;

    private final InputValidator validator;

    /**
     * The time zone of all routes, null if they have several: the date of a query's time in this zone is the service
     * day the days to scan are around.
     */
    private final @Nullable ZoneId zoneId;

    RaptorRouter(Lookup lookup, StopContext stopContext, RouteTraversal routeTraversal, TripTransfers tripTransfers,
                 RaptorConfig config) {
        this.lookup = lookup;
        this.stopContext = stopContext;
        this.routeTraversal = routeTraversal;
        this.tripTransfers = tripTransfers;
        this.config = config;
        config.getMaskProvider().setTripIds(lookup.routeTripIds());
        this.stopTimeProvider = new StopTimeProvider(this, config.getMaskProvider(), config.getStopTimeCacheSize(),
                config.getStopTimeCacheStrategy());
        validator = new InputValidator(lookup.stops());
        ZoneId[] zoneIds = Arrays.stream(routeTraversal.routes()).map(Route::zoneId).distinct().toArray(ZoneId[]::new);
        zoneId = zoneIds.length == 1 ? zoneIds[0] : null;
    }

    public static RaptorRouterBuilder builder(RaptorConfig config) {
        return new RaptorRouterBuilder(config);
    }

    public void prepareStopTimesForDate(LocalDate date) {
        stopTimeProvider.getStopTimesForDate(date, QueryConfig.defaults());
    }

    @Override
    public List<Connection> connectionQuery(Map<String, OffsetDateTime> sourceStops, Map<String, Integer> targetStops,
                                            TimeType timeType, QueryConfig config) {
        return routeConnections(sourceStops, targetStops, timeType, 0, config);
    }

    @Override
    public List<Connection> connectionRangeQuery(Map<String, OffsetDateTime> sourceStops,
                                                 Map<String, Integer> targetStops, TimeType timeType,
                                                 Duration timeWindow, QueryConfig config) {
        List<Connection> connections = new ArrayList<>(
                routeConnections(sourceStops, targetStops, timeType, InputValidator.validateTimeWindow(timeWindow),
                        config));
        connections.sort(Comparator.comparing(Connection::getDepartureTime).thenComparing(Connection::getArrivalTime));

        return connections;
    }

    @Override
    public Map<String, Connection> isolineQuery(Map<String, OffsetDateTime> sourceStops, TimeType timeType,
                                                QueryConfig config) {
        return routeIsolines(sourceStops, timeType, 0, config);
    }

    @Override
    public Map<String, Connection> isolineRangeQuery(Map<String, OffsetDateTime> sourceStops, TimeType timeType,
                                                     Duration timeWindow, QueryConfig config) {
        return routeIsolines(sourceStops, timeType, InputValidator.validateTimeWindow(timeWindow), config);
    }

    private Map<String, Connection> routeIsolines(Map<String, OffsetDateTime> sourceStops, TimeType timeType,
                                                  int timeWindow, QueryConfig config) {
        InputValidator.checkNonNullOrEmptyStops(sourceStops, "Source");
        InputValidator.validateSourceStopTimes(sourceStops);

        log.debug("Routing isolines {} {} at {} over a time window of {} seconds",
                timeType == TimeType.DEPARTURE ? "departing from" : "arriving at", sourceStops.keySet(),
                sourceStops.values().stream().toList(), timeWindow);

        OffsetDateTime queryDateTime = DateTimeConverter.getReference(sourceStops, timeType);
        OffsetDateTime referenceDateTime = toTimetableZone(queryDateTime);
        LocalDate referenceDate = referenceDateTime.toLocalDate();
        Map<Integer, Integer> validatedSourceStopIdx = validator.validateStopsAndGetIndices(
                DateTimeConverter.mapToUtcSeconds(sourceStops, referenceDate));

        int[] sourceStopIndices = validatedSourceStopIdx.keySet().stream().mapToInt(Integer::intValue).toArray();
        int[] refStopTimes = validatedSourceStopIdx.values().stream().mapToInt(Integer::intValue).toArray();
        QueryState.@Nullable Label[] labels = new Query(this, sourceStopIndices, new int[]{}, refStopTimes, new int[]{},
                config, timeType, timeWindow, referenceDateTime, this.config).routeIsolines();

        return new LabelPostprocessor(this, timeType, referenceDate, queryDateTime.getOffset(), sourceStopIndices,
                refStopTimes, timeWindow).reconstructIsolines(labels);
    }

    /**
     * This is the main method to route from source to target stops. The method will spawn from the source stops and
     * expand footpaths and routes until the target stops are reached. The method will return the pareto-optimal
     * connections.
     * <p>
     * Note, in case the time type is arrival, the source stop is the arrival stop (last stop of the connection) and the
     * route is calculated backwards in time, searching for the latest possible departure at the departure stop (target
     * stops).
     *
     * @param sourceStops is a map of stop ids and departure/arrival times depending on the time type
     * @param targetStops is a map of stop ids and walk durations to target stops
     * @param timeType    is the type of time to route for (arrival or departure)
     * @param timeWindow  is the time window of a range query in seconds, 0 for a query at the source times
     * @param config      is the query configuration
     * @return a list of pareto-optimal connections
     */
    private List<Connection> routeConnections(Map<String, OffsetDateTime> sourceStops, Map<String, Integer> targetStops,
                                              TimeType timeType, int timeWindow, QueryConfig config) {
        InputValidator.checkNonNullOrEmptyStops(sourceStops, "Source");
        InputValidator.checkNonNullOrEmptyStops(targetStops, "Target");
        InputValidator.validateSourceStopTimes(sourceStops);

        log.debug("Routing connections {} {} at {} to {} over a time window of {} seconds",
                timeType == TimeType.DEPARTURE ? "departing from" : "arriving at", sourceStops.keySet(),
                sourceStops.values().stream().toList(), targetStops.keySet(), timeWindow);

        OffsetDateTime queryDateTime = DateTimeConverter.getReference(sourceStops, timeType);
        OffsetDateTime referenceDateTime = toTimetableZone(queryDateTime);
        LocalDate referenceDate = referenceDateTime.toLocalDate();
        Map<String, Integer> sourceStopsSecondsOfDay = DateTimeConverter.mapToUtcSeconds(sourceStops, referenceDate);
        Map<Integer, Integer> validatedSourceStops = validator.validateStopsAndGetIndices(sourceStopsSecondsOfDay);
        Map<Integer, Integer> validatedTargetStops = validator.validateStopsAndGetIndices(targetStops);
        InputValidator.validateStopPermutations(sourceStopsSecondsOfDay, targetStops);

        int[] sourceStopIndices = validatedSourceStops.keySet().stream().mapToInt(Integer::intValue).toArray();
        int[] sourceTimes = validatedSourceStops.values().stream().mapToInt(Integer::intValue).toArray();
        int[] targetStopIndices = validatedTargetStops.keySet().stream().mapToInt(Integer::intValue).toArray();
        int[] walkDurationsToTarget = validatedTargetStops.values().stream().mapToInt(Integer::intValue).toArray();

        List<QueryState.Label> targetLabels = new Query(this, sourceStopIndices, targetStopIndices, sourceTimes,
                walkDurationsToTarget, config, timeType, timeWindow, referenceDateTime, this.config).routeConnections();

        return new LabelPostprocessor(this, timeType, referenceDate, queryDateTime.getOffset(), sourceStopIndices,
                sourceTimes, timeWindow).reconstructConnections(targetLabels);
    }

    /**
     * Writes the time of a query in the time zone of the timetable, so that the days to scan are around the service day
     * it falls on, whatever offset the query writes it in. If the routes have several time zones, the time stays in the
     * query's offset.
     */
    private OffsetDateTime toTimetableZone(OffsetDateTime dateTime) {
        return zoneId == null ? dateTime : dateTime.atZoneSameInstant(zoneId).toOffsetDateTime();
    }

    /**
     * Validate inputs to raptor.
     */
    @RequiredArgsConstructor
    private static class InputValidator {
        private static final int MIN_WALK_DURATION_TO_TARGET = 0;
        private static final int MAX_DIFFERENCE_IN_SOURCE_STOP_TIMES = 24 * 60 * 60;

        private final Map<String, Integer> stopsToIdx;

        /**
         * Validates the time window of a range query.
         *
         * @return the time window in whole seconds.
         */
        private static int validateTimeWindow(Duration timeWindow) {
            if (timeWindow.compareTo(Duration.ofSeconds(1)) < 0) {
                throw new IllegalArgumentException("Time window must be at least one second.");
            }
            if (timeWindow.compareTo(Duration.ofSeconds(Integer.MAX_VALUE)) > 0) {
                throw new IllegalArgumentException(
                        "Time window must not be longer than " + Integer.MAX_VALUE + " seconds.");
            }

            return (int) timeWindow.toSeconds();
        }

        private static void checkNonNullOrEmptyStops(@Nullable Map<String, ?> stops, String labelSource) {
            if (stops == null) {
                throw new InvalidStopException(String.format("%s stops must not be null.", labelSource));
            }
            if (stops.isEmpty()) {
                throw new InvalidStopException(String.format("%s stops must not be empty.", labelSource));
            }
        }

        private static void validateSourceStopTimes(Map<String, OffsetDateTime> sourceStops) {
            // check that no null values are present
            if (sourceStops.values().stream().anyMatch(Objects::isNull)) {
                throw new InvalidTimeException("Source stop times must not be null.");
            }

            // get min and max values
            OffsetDateTime min = sourceStops.values().stream().min(OffsetDateTime::compareTo).orElseThrow();
            OffsetDateTime max = sourceStops.values().stream().max(OffsetDateTime::compareTo).orElseThrow();
            if (Duration.between(min, max).toSeconds() > MAX_DIFFERENCE_IN_SOURCE_STOP_TIMES) {
                throw new InvalidTimeException("Difference between source stop times must be less than 24 hours.");
            }
        }

        private static void validateStopPermutations(Map<String, Integer> sourceStops,
                                                     Map<String, Integer> targetStops) {
            targetStops.values().forEach(InputValidator::validateWalkDurationToTarget);

            // ensure departure and arrival stops are not the same
            if (!Collections.disjoint(sourceStops.keySet(), targetStops.keySet())) {
                throw new InvalidStopException("Source and target stop IDs must not be the same.");
            }
        }

        private static void validateWalkDurationToTarget(int duration) {
            if (duration < MIN_WALK_DURATION_TO_TARGET) {
                throw new IllegalArgumentException(
                        "Walk duration to target must be greater or equal to " + MIN_WALK_DURATION_TO_TARGET + "seconds.");
            }
        }

        /**
         * Validate the stops provided in the query. This method will check that the map of stop ids and their
         * corresponding departure / walk to target times are valid. This is done by checking if the map is not empty
         * and then checking each entry if the stop id is present in the lookup. If not it is removed from the query. If
         * no valid stops are found an InvalidStopException is thrown.
         *
         * @param stops the stops to validate.
         * @return a map of valid stop IDs and their corresponding departure / walk to target times.
         */
        private Map<Integer, Integer> validateStopsAndGetIndices(Map<String, Integer> stops) {
            if (stops.isEmpty()) {
                throw new InvalidStopException("At least one stop ID must be provided.");
            }

            // loop over all stop pairs and check if stop exists in raptor, then validate departure time; ordered by
            // stop index, so that of stops reached equally well the same one is taken whatever order the map has
            Map<Integer, Integer> validStopIds = new TreeMap<>();
            for (Map.Entry<String, Integer> entry : stops.entrySet()) {
                String stopId = entry.getKey();
                int time = entry.getValue();

                if (stopsToIdx.containsKey(stopId)) {
                    validStopIds.put(stopsToIdx.get(stopId), time);
                } else {
                    log.debug("Stop ID {} not found in lookup removing from query.", entry.getKey());
                }
            }

            if (validStopIds.isEmpty()) {
                throw new InvalidStopException("No valid stops provided.");
            }

            return validStopIds;
        }
    }

}
