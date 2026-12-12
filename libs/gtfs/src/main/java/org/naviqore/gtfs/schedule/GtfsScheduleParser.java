package org.naviqore.gtfs.schedule;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.csv.CSVRecord;
import org.jspecify.annotations.Nullable;
import org.naviqore.gtfs.schedule.model.GtfsScheduleBuilder;
import org.naviqore.gtfs.schedule.type.ExceptionType;
import org.naviqore.gtfs.schedule.type.LocationType;
import org.naviqore.gtfs.schedule.type.RouteType;
import org.naviqore.timetable.type.*;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;
import java.util.function.Consumer;

/**
 * GTFS CSV records parser, in two steps: a record is read into the values the schedule builder takes, which any thread
 * may do, and they are added to the builder, which the thread building the schedule does, in the order of the records.
 * A record that fails to be read fails, or is skipped with a warning, only when it is added, so that the schedule, its
 * warnings and its failures are those of reading and adding each record in turn.
 * <p>
 * The columns of a file are resolved once from its header (see {@link #columns}), which must have the columns the
 * parser requires, and a field is read by its index. A value that does not follow the format GTFS specifies for its
 * field, such as a code written as {@code 1.0}, an unknown code, a time that is not one or an empty id, fails the
 * reading of the feed in every file, naming the file, the record and the field (see {@link GtfsFormatException}). A
 * calendar date, trip, stop time or transfer that is well-formed but does not fit the schedule, such as one naming a
 * trip or stop the schedule does not have, is skipped with a warning, as is a stop time without times and a transfer
 * that names a call the schedule does not have, such as one at a stop time skipped for lacking its times.
 *
 * @author munterfi
 */
@Slf4j
class GtfsScheduleParser {

    // strict, so that a date that does not exist, such as 20070230, fails instead of falling on the last of its month
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("uuuuMMdd")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final Map<String, DayOfWeek> DAY_MAPPINGS = Map.of("monday", DayOfWeek.MONDAY, "tuesday",
            DayOfWeek.TUESDAY, "wednesday", DayOfWeek.WEDNESDAY, "thursday", DayOfWeek.THURSDAY, "friday",
            DayOfWeek.FRIDAY, "saturday", DayOfWeek.SATURDAY, "sunday", DayOfWeek.SUNDAY);
    private static final EnumMap<GtfsScheduleFile, Reader> READERS = new EnumMap<>(
            Map.of(GtfsScheduleFile.FEED_INFO, GtfsScheduleParser::readFeedInfo, GtfsScheduleFile.AGENCY,
                    GtfsScheduleParser::readAgency, GtfsScheduleFile.CALENDAR, GtfsScheduleParser::readCalendar,
                    GtfsScheduleFile.CALENDAR_DATES, GtfsScheduleParser::readCalendarDate, GtfsScheduleFile.STOPS,
                    GtfsScheduleParser::readStop, GtfsScheduleFile.ROUTES, GtfsScheduleParser::readRoute,
                    GtfsScheduleFile.TRIPS, GtfsScheduleParser::readTrip, GtfsScheduleFile.STOP_TIMES,
                    GtfsScheduleParser::readStopTime, GtfsScheduleFile.TRANSFERS, GtfsScheduleParser::readTransfer));

    private final GtfsScheduleBuilder builder;

    public GtfsScheduleParser(GtfsScheduleBuilder builder) {
        this.builder = builder;
    }

    /**
     * Resolves the columns of a file from its header.
     *
     * @throws GtfsFormatException if the header lacks a column the parser requires
     */
    static Columns columns(GtfsScheduleFile fileType, List<String> header) {
        return Columns.of(fileType.getFileName(), header, requiredColumns(fileType));
    }

    /**
     * The columns the parser requires of a file: those GTFS requires that it reads, and those it reads as if GTFS
     * required them, such as the agency of a route.
     */
    private static List<String> requiredColumns(GtfsScheduleFile fileType) {
        return switch (fileType) {
            case FEED_INFO -> List.of();
            case AGENCY -> List.of("agency_id", "agency_name", "agency_url", "agency_timezone");
            case CALENDAR ->
                    List.of("service_id", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
                            "start_date", "end_date");
            case CALENDAR_DATES -> List.of("service_id", "date", "exception_type");
            case STOPS -> List.of("stop_id", "stop_name", "stop_lat", "stop_lon");
            case ROUTES -> List.of("route_id", "agency_id", "route_short_name", "route_long_name", "route_type");
            case TRIPS -> List.of("route_id", "service_id", "trip_id");
            case STOP_TIMES -> List.of("trip_id", "arrival_time", "departure_time", "stop_id", "stop_sequence");
            case TRANSFERS -> List.of("transfer_type");
        };
    }

    /**
     * Reads a record into the values of the schedule, on any thread.
     *
     * @param record   the record
     * @param columns  the columns of its file
     * @param fileType the file it is a record of
     * @return the values, to be added with {@link #add(ParsedRecord)}
     * @throws IllegalArgumentException if the file type is not supported
     */
    static ParsedRecord read(CSVRecord record, Columns columns, GtfsScheduleFile fileType) {
        Reader reader = READERS.get(fileType);
        if (reader == null) {
            throw new IllegalArgumentException("Unsupported GTFS file type for parsing: " + fileType);
        }
        try {
            return reader.read(record, columns);
        } catch (InvalidFieldException e) {
            InvalidFieldException invalid = e.of(idOf(record, columns, fileType));
            return _ -> {
                throw invalid;
            };
        } catch (RuntimeException e) {
            // fails where the record is added, as it did when records were read and added in turn
            return _ -> {
                throw e;
            };
        }
    }

    /**
     * The fields that identify a record, to name it in a failure.
     */
    private static String idOf(CSVRecord record, Columns columns, GtfsScheduleFile fileType) {
        List<String> fields = switch (fileType) {
            // the file has a single record
            case FEED_INFO -> List.of();
            case AGENCY -> List.of("agency_id");
            case CALENDAR -> List.of("service_id");
            case CALENDAR_DATES -> List.of("service_id", "date");
            case STOPS -> List.of("stop_id");
            case ROUTES -> List.of("route_id");
            case TRIPS -> List.of("trip_id");
            case STOP_TIMES -> List.of("trip_id", "stop_sequence");
            case TRANSFERS ->
                    List.of("from_stop_id", "to_stop_id", "from_route_id", "to_route_id", "from_trip_id", "to_trip_id");
        };
        StringJoiner id = new StringJoiner(", ");
        for (String field : fields) {
            String value = columns.get(record, field);
            if (!value.isEmpty()) {
                id.add(field + "=" + value);
            }
        }
        return id.toString();
    }

    private static boolean parseServiceDay(String value) {
        return switch (value) {
            case "1" -> true;
            case "0" -> false;
            default -> throw new IllegalArgumentException("A service day is 0 or 1");
        };
    }

    private static LocalDate parseDate(String value) {
        return LocalDate.parse(value, DATE_FORMATTER);
    }

    // a stop sequence may be any non-negative integer; one beyond an int is not kept, as from StopTime.NO_STOP_SEQUENCE
    private static int parseStopSequence(String value) {
        long stopSequence = Long.parseLong(value);
        if (stopSequence < 0) {
            throw new IllegalArgumentException("A stop sequence is not negative");
        }
        return (int) Math.min(stopSequence, Integer.MAX_VALUE);
    }

    private static ParsedRecord readFeedInfo(CSVRecord record, Columns columns) {
        String version = columns.get(record, "feed_version");
        return builder -> {
            try {
                builder.setFeedVersion(version.isEmpty() ? null : version);
                return true;
            } catch (IllegalArgumentException e) {
                log.warn("Skipping feed info: {}", e.getMessage());
                return false;
            }
        };
    }

    private static ParsedRecord readAgency(CSVRecord record, Columns columns) {
        String id = columns.get(record, "agency_id");
        String name = columns.get(record, "agency_name");
        String url = columns.get(record, "agency_url");
        ZoneId timezone = columns.parse(record, "agency_timezone", ZoneId::of);

        return added(builder -> builder.addAgency(id, name, url, timezone));
    }

    private static ParsedRecord readCalendar(CSVRecord record, Columns columns) {
        EnumSet<DayOfWeek> serviceDays = EnumSet.noneOf(DayOfWeek.class);
        DAY_MAPPINGS.forEach((key, value) -> {
            if (columns.parse(record, key, GtfsScheduleParser::parseServiceDay)) {
                serviceDays.add(value);
            }
        });
        String id = columns.required(record, "service_id");
        LocalDate startDate = columns.parse(record, "start_date", GtfsScheduleParser::parseDate);
        LocalDate endDate = columns.parse(record, "end_date", GtfsScheduleParser::parseDate);

        return added(builder -> builder.addCalendar(id, serviceDays, startDate, endDate));
    }

    private static ParsedRecord readCalendarDate(CSVRecord record, Columns columns) {
        String serviceId = columns.required(record, "service_id");
        String date = columns.get(record, "date");
        LocalDate day = Columns.parse("date", date, GtfsScheduleParser::parseDate);
        ExceptionType type = columns.parse(record, "exception_type", ExceptionType::parse);
        return builder -> {
            try {
                builder.addCalendarDate(serviceId, day, type);
                return true;
            } catch (IllegalArgumentException e) {
                log.warn("Skipping invalid calendar date {}: {}", date, e.getMessage());
                return false;
            }
        };
    }

    private static ParsedRecord readStop(CSVRecord record, Columns columns) {
        String id = columns.required(record, "stop_id");
        String name = columns.get(record, "stop_name");
        double latitude = columns.parse(record, "stop_lat", Double::parseDouble);
        double longitude = columns.parse(record, "stop_lon", Double::parseDouble);
        String parent = columns.get(record, "parent_station");
        AccessibilityInformation wheelchairBoarding = columns.parseOrDefault(record, "wheelchair_boarding", "0",
                AccessibilityInformation::parse);
        LocationType locationType = columns.parseOrDefault(record, "location_type", "0", LocationType::parse);

        return added(
                builder -> builder.addStop(id, name, latitude, longitude, parent, wheelchairBoarding, locationType));
    }

    private static ParsedRecord readRoute(CSVRecord record, Columns columns) {
        String id = columns.required(record, "route_id");
        String agency = columns.get(record, "agency_id");
        String shortName = columns.get(record, "route_short_name");
        String longName = columns.get(record, "route_long_name");
        RouteType type = columns.parse(record, "route_type", RouteType::parse);

        return added(builder -> builder.addRoute(id, agency, shortName, longName, type));
    }

    private static ParsedRecord readTrip(CSVRecord record, Columns columns) {
        String id = columns.required(record, "trip_id");
        String route = columns.required(record, "route_id");
        String service = columns.required(record, "service_id");
        String headSign = columns.get(record, "trip_headsign");
        AccessibilityInformation wheelchairAccessible = columns.parseOrDefault(record, "wheelchair_accessible", "0",
                AccessibilityInformation::parse);
        BikeInformation bikesAllowed = columns.parseOrDefault(record, "bikes_allowed", "0", BikeInformation::parse);
        return builder -> {
            try {
                builder.addTrip(id, route, service, headSign, wheelchairAccessible, bikesAllowed);
                return true;
            } catch (IllegalArgumentException e) {
                log.warn("Skipping invalid trip {}: {}", id, e.getMessage());
                return false;
            }
        };
    }

    private static ParsedRecord readStopTime(CSVRecord record, Columns columns) {
        String trip = columns.required(record, "trip_id");
        String stop = columns.required(record, "stop_id");
        int stopSequence = Columns.parse("stop_sequence", columns.required(record, "stop_sequence"),
                GtfsScheduleParser::parseStopSequence);
        String arrivalTime = columns.get(record, "arrival_time");
        String departureTime = columns.get(record, "departure_time");
        // GTFS leaves the times of a stop time between timepoints out, which the schedule cannot place
        if (arrivalTime.isEmpty() || departureTime.isEmpty()) {
            return _ -> warnStopTime(trip, stop, "it has no times");
        }
        ServiceDayTime arrival = Columns.parse("arrival_time", arrivalTime, ServiceDayTime::parse);
        ServiceDayTime departure = Columns.parse("departure_time", departureTime, ServiceDayTime::parse);
        PickupDropOffType pickupType = columns.parseOrDefault(record, "pickup_type", "0", PickupDropOffType::parse);
        PickupDropOffType dropOffType = columns.parseOrDefault(record, "drop_off_type", "0", PickupDropOffType::parse);
        return builder -> {
            try {
                builder.addStopTime(trip, stop, stopSequence, arrival, departure, pickupType, dropOffType);
                return true;
            } catch (IllegalArgumentException e) {
                return warnStopTime(trip, stop, e.getMessage());
            }
        };
    }

    private static boolean warnStopTime(String trip, String stop, @Nullable String reason) {
        log.warn("Skipping invalid stop time {}-{}: {}", trip, stop, reason);
        return false;
    }

    private static ParsedRecord readTransfer(CSVRecord record, Columns columns) {
        TransferRow row = new TransferRow(getIdOrNull(record, columns, "from_stop_id"),
                getIdOrNull(record, columns, "to_stop_id"), getIdOrNull(record, columns, "from_route_id"),
                getIdOrNull(record, columns, "to_route_id"), getIdOrNull(record, columns, "from_trip_id"),
                getIdOrNull(record, columns, "to_trip_id"));
        // an empty transfer type is a recommended transfer point
        TransferType type = columns.parseOrDefault(record, "transfer_type", "0", TransferType::parse);
        String minTransferTime = columns.get(record, "min_transfer_time");
        Integer minimum = minTransferTime.isEmpty() ? null : Columns.parse("min_transfer_time", minTransferTime,
                Integer::parseInt);
        return builder -> {
            try {
                builder.addTransfer(row.fromStopId(), row.toStopId(), row.fromRouteId(), row.toRouteId(),
                        row.fromTripId(), row.toTripId(), type, minimum);
                return true;
            } catch (IllegalArgumentException e) {
                log.warn("Skipping invalid transfer {}: {}", row, e.getMessage());
                return false;
            }
        };
    }

    private static @Nullable String getIdOrNull(CSVRecord record, Columns columns, String fieldName) {
        String id = columns.get(record, fieldName);
        return id.isEmpty() ? null : id;
    }

    /**
     * The values of a record that are always added, or fail.
     */
    private static ParsedRecord added(Consumer<GtfsScheduleBuilder> adding) {
        return builder -> {
            adding.accept(builder);
            return true;
        };
    }

    /**
     * Adds the values of a record to the schedule builder.
     *
     * @return whether they were added, or skipped with a warning
     */
    public boolean add(ParsedRecord record) {
        return record.addTo(builder);
    }

    /**
     * Reads a record of a file into the values of the schedule.
     */
    @FunctionalInterface
    private interface Reader {

        ParsedRecord read(CSVRecord record, Columns columns);
    }

    /**
     * A record read into the values of the schedule, which are added to the builder when it is added.
     */
    @FunctionalInterface
    interface ParsedRecord {

        /**
         * Adds the values to the builder, or skips them with a warning.
         *
         * @return whether the values were added
         */
        boolean addTo(GtfsScheduleBuilder builder);
    }

    /**
     * The fields that identify a row of transfers.txt, to name it in a warning.
     */
    private record TransferRow(@Nullable String fromStopId, @Nullable String toStopId, @Nullable String fromRouteId,
                               @Nullable String toRouteId, @Nullable String fromTripId, @Nullable String toTripId) {

        private static void add(StringJoiner fields, String name, @Nullable String value) {
            if (value != null) {
                fields.add(name + "=" + value);
            }
        }

        @Override
        public String toString() {
            StringJoiner fields = new StringJoiner(", ", "[", "]");
            add(fields, "from_stop_id", fromStopId);
            add(fields, "to_stop_id", toStopId);
            add(fields, "from_route_id", fromRouteId);
            add(fields, "to_route_id", toRouteId);
            add(fields, "from_trip_id", fromTripId);
            add(fields, "to_trip_id", toTripId);
            return fields.toString();
        }
    }

}
