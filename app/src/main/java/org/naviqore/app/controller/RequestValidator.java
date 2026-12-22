package org.naviqore.app.controller;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.naviqore.app.dto.StopType;
import org.naviqore.app.exception.*;
import org.naviqore.service.*;
import org.naviqore.utils.spatial.GeoCoordinate;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Validator for all REST API request parameters and business rules.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class RequestValidator {

    /**
     * Creates and validates a GeoCoordinate from latitude and longitude.
     *
     * @throws InvalidCoordinatesException if coordinates are invalid
     */
    static GeoCoordinate createCoordinate(double latitude, double longitude) {
        try {
            return new GeoCoordinate(latitude, longitude);
        } catch (IllegalArgumentException e) {
            throw new InvalidCoordinatesException(
                    "Invalid coordinates. Latitude must be between -90 and 90, longitude must be between -180 and 180.",
                    e);
        }
    }

    /**
     * Validates and retrieves a coordinate from latitude/longitude parameters if stop ID is not provided.
     *
     * @return GeoCoordinate if stop ID is null and coordinates are valid, null if stop ID is provided
     * @throws InvalidParametersException  if parameter combination is invalid
     * @throws InvalidCoordinatesException if coordinates are invalid
     */
    static @Nullable GeoCoordinate getCoordinateIfAvailable(@Nullable String stopId, @Nullable Double latitude,
                                                            @Nullable Double longitude, StopType stopType) {
        validateStopParametersMutualExclusivity(stopId, latitude, longitude, stopType);
        if (stopId != null) {
            return null;
        }
        // validated: without a stop ID, both coordinates are given
        assert latitude != null && longitude != null;
        return createCoordinate(latitude, longitude);
    }

    /**
     * Validates that source and target coordinates are different.
     *
     * @throws InvalidParametersException if coordinates are the same
     */
    static void validateCoordinatesAreDifferent(GeoCoordinate sourceCoordinate, GeoCoordinate targetCoordinate) {
        if (sourceCoordinate.equals(targetCoordinate)) {
            throw new InvalidParametersException(
                    "Source and target coordinates cannot be the same. Please provide different coordinates.");
        }
    }

    /**
     * Validates that the date of a datetime in the time zone of the schedule is within its validity period and sets the
     * default if null.
     *
     * @return validated datetime (or current datetime if null)
     * @throws InvalidDateTimeException if datetime is outside validity period
     */
    static OffsetDateTime validateAndSetDefaultDateTime(@Nullable OffsetDateTime dateTime,
                                                        ScheduleInformationService service) {
        dateTime = (dateTime == null) ? OffsetDateTime.now(ZoneId.systemDefault()) : dateTime;

        if (service.getValidity().isWithin(dateTime)) {
            return dateTime;
        }

        LocalDateTime startDate = service.getValidity().getStartDate().atStartOfDay();
        LocalDateTime endDate = service.getValidity().getEndDate().atTime(23, 59, 59);

        throw new InvalidDateTimeException(
                String.format("DateTime '%s' is outside the schedule validity period. Valid range is '%s' to '%s'.",
                        dateTime.truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                        startDate.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                        endDate.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)));
    }

    /**
     * Validates that until datetime is after from datetime.
     *
     * @throws InvalidParametersException if until datetime is before from datetime
     */
    static void validateTimeWindow(OffsetDateTime from, OffsetDateTime until) {
        if (until.isBefore(from)) {
            throw new InvalidParametersException("Until date time must be after from date time.");
        }
    }

    /**
     * Validates that the time window of a routing request is no longer than the application allows.
     *
     * @throws InvalidParametersException if the time window is longer than the maximum
     */
    static void validateTimeWindowDuration(int timeWindowDuration, int maximum) {
        if (timeWindowDuration > maximum) {
            throw new InvalidParametersException("Time window duration cannot be longer than " + maximum + " seconds.");
        }
    }

    /**
     * Validates and retrieves a stop by ID if provided.
     *
     * @return Stop if stop ID is provided and exists, null if stop ID is null
     * @throws StopNotFoundException if stop ID is provided but not found
     */
    static @Nullable Stop getStopIfAvailable(@Nullable String stopId, PublicTransitService service, StopType stopType) {
        if (stopId == null) {
            return null;
        }
        try {
            return service.getStopById(stopId);
        } catch (org.naviqore.service.exception.StopNotFoundException e) {
            throw new StopNotFoundException(stopId, stopType);
        }
    }

    /**
     * Retrieves a stop by ID (for schedule endpoints).
     *
     * @throws StopNotFoundException if stop ID is not found
     */
    static Stop getStopById(String stopId, ScheduleInformationService service) {
        try {
            return service.getStopById(stopId);
        } catch (org.naviqore.service.exception.StopNotFoundException e) {
            throw new StopNotFoundException(stopId, null);
        }
    }

    /**
     * Validates that source and target stops are different.
     *
     * @throws InvalidParametersException if stops are the same
     */
    static void validateStopsAreDifferent(String sourceStopId, String targetStopId) {
        if (sourceStopId.equals(targetStopId)) {
            throw new InvalidParametersException(
                    "Source and target stop cannot be the same. Please provide different stops.");
        }
    }

    /**
     * Validates routing query parameters against service capabilities, given as the values of the query configuration
     * with the defaults set. A parameter that is not supported is named as in the request.
     *
     * @throws UnsupportedRoutingFeatureException if a requested feature is not supported
     */
    static void validateRoutingFeatureSupport(int maximumWalkDuration, int maximumTransfers, int maximumTravelDuration,
                                              int minimumTransferDuration, boolean wheelchairAccessible,
                                              boolean bikeAllowed, Set<String> travelModes, RoutingFeatures features) {
        if (maximumWalkDuration != Integer.MAX_VALUE && !features.supportsMaximumWalkDuration()) {
            throw unsupportedParameter("maxWalkDuration");
        }
        if (maximumTransfers != Integer.MAX_VALUE && !features.supportsMaximumTransfers()) {
            throw unsupportedParameter("maxTransfers");
        }
        if (maximumTravelDuration != Integer.MAX_VALUE && !features.supportsMaximumTravelDuration()) {
            throw unsupportedParameter("maxTravelDuration");
        }
        if (minimumTransferDuration != 0 && !features.supportsMinimumTransferDuration()) {
            throw unsupportedParameter("minTransferDuration");
        }
        if (wheelchairAccessible && !features.supportsWheelchairAccessible()) {
            throw unsupportedParameter("wheelchairAccessible");
        }
        if (bikeAllowed && !features.supportsBikeAllowed()) {
            throw unsupportedParameter("bikeAllowed");
        }
        if (!travelModes.isEmpty() && !features.supportsTravelModes()) {
            throw unsupportedParameter("travelModes");
        }
    }

    /**
     * Validates that the travel modes of a routing query are travel modes of the schedule.
     *
     * @throws InvalidParametersException if a travel mode is not one of the schedule
     */
    static void validateTravelModes(Set<String> travelModes, ScheduleInformationService service) {
        if (travelModes.isEmpty()) {
            return;
        }
        List<String> ids = service.getTravelModes().stream().map(TravelMode::id).toList();
        for (String travelMode : travelModes) {
            if (!ids.contains(travelMode)) {
                throw new InvalidParametersException(
                        String.format("Unknown travel mode '%s'; those of the schedule are %s, see GET /schedule.",
                                travelMode, String.join(", ", ids)));
            }
        }
    }

    private static UnsupportedRoutingFeatureException unsupportedParameter(String name) {
        return new UnsupportedRoutingFeatureException(
                String.format("The parameter '%s' is not supported by this service.", name));
    }

    /**
     * Validates that either stop ID or coordinates are provided, but not both.
     *
     * @throws InvalidParametersException if validation fails
     */
    private static void validateStopParametersMutualExclusivity(@Nullable String stopId, @Nullable Double latitude,
                                                                @Nullable Double longitude, StopType stopType) {
        String stopTypeLabel = stopType.name().toLowerCase(Locale.ROOT);
        if (stopId == null) {
            if (latitude == null || longitude == null) {
                throw new InvalidParametersException(
                        String.format("Either %sStopId or both %sLatitude and %sLongitude must be provided.",
                                stopTypeLabel, stopTypeLabel, stopTypeLabel));
            }
        } else {
            if (latitude != null || longitude != null) {
                throw new InvalidParametersException(String.format(
                        "Provide either %sStopId or coordinates (%sLatitude and %sLongitude), but not both.",
                        stopTypeLabel, stopTypeLabel, stopTypeLabel));
            }
        }
    }
}

