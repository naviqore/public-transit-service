package org.naviqore.service.raptor;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.naviqore.raptor.QueryConfig;
import org.naviqore.service.*;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.raptor.convert.RealtimeTrips;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.realtime.StopTimeUpdate;
import org.naviqore.timetable.realtime.TripUpdate;
import org.naviqore.timetable.type.AccessibilityInformation;
import org.naviqore.timetable.type.BikeInformation;
import org.naviqore.timetable.type.ServiceDayTime;
import org.naviqore.utils.search.SearchIndex;
import org.naviqore.utils.spatial.GeoCoordinate;

import java.time.*;
import java.util.*;

@NoArgsConstructor(access = AccessLevel.NONE)
public final class TypeMapper {

    private static final ServiceDayTime START_OF_SERVICE_DAY = new ServiceDayTime(0);

    public static Stop map(org.naviqore.timetable.model.Stop stop) {
        return new RaptorServiceStop(stop.getId(), stop.getName(), stop.getCoordinate());
    }

    public static Route map(org.naviqore.timetable.model.Route route) {
        return new RaptorServiceRoute(route.getId(), route.getLongName(), route.getShortName(),
                map(route.getTravelMode()), route.getRouteTypeDescription(), route.getAgency().name());
    }

    public static Trip map(org.naviqore.timetable.model.Trip trip, LocalDate date) {
        return map(trip, date, null);
    }

    /**
     * Maps a trip on a service day: at the times its realtime update expects, if it has one that day, and as
     * scheduled.
     */
    public static Trip map(org.naviqore.timetable.model.Trip trip, LocalDate date, @Nullable TripUpdate update) {
        // create stop times, counted from the start of the service day, which is the same for all of them
        ZoneId zoneId = trip.getRoute().getAgency().timezone();
        Instant startOfServiceDay = START_OF_SERVICE_DAY.toZonedDateTime(date, zoneId).toInstant();
        List<? extends org.naviqore.timetable.model.StopTime> scheduledStopTimes = trip.getStopTimes();
        // a canceled trip is expected at no times, so it is given at the scheduled ones
        List<StopTimeUpdate> stopTimeUpdates = update == null || update.canceled() ? null : update.stopTimeUpdates();
        List<RaptorServiceStopTime> stopTimes = new ArrayList<>(scheduledStopTimes.size());
        for (int i = 0; i < scheduledStopTimes.size(); i++) {
            org.naviqore.timetable.model.StopTime stopTime = scheduledStopTimes.get(i);
            OffsetDateTime scheduledArrival = toOffsetDateTime(stopTime.arrival(), startOfServiceDay, zoneId);
            OffsetDateTime scheduledDeparture = toOffsetDateTime(stopTime.departure(), startOfServiceDay, zoneId);
            if (stopTimeUpdates != null) {
                StopTimeUpdate stopTimeUpdate = stopTimeUpdates.get(i);
                stopTimes.add(new RaptorServiceStopTime(map(stopTime.stop()),
                        toOffsetDateTime(stopTimeUpdate.arrival(), startOfServiceDay, zoneId),
                        toOffsetDateTime(stopTimeUpdate.departure(), startOfServiceDay, zoneId), scheduledArrival,
                        scheduledDeparture, stopTimeUpdate.skipped()));
            } else {
                stopTimes.add(new RaptorServiceStopTime(map(stopTime.stop()), scheduledArrival, scheduledDeparture,
                        scheduledArrival, scheduledDeparture, false));
            }
        }

        // initialize trip, needs a cast to stop times from stop time impl (list)
        RaptorServiceTrip raptorServiceTrip = new RaptorServiceTrip(trip.getId(), trip.getHeadSign(),
                map(trip.getRoute()), stopTimes.stream().map(stopTime -> (StopTime) stopTime).toList(),
                trip.getBikesAllowed() == BikeInformation.ALLOWED,
                trip.getWheelchairAccessible() == AccessibilityInformation.ACCESSIBLE, update != null,
                update != null && update.canceled());

        // set trip on stop times
        stopTimes.forEach(stopTime -> stopTime.setTrip(raptorServiceTrip));

        return raptorServiceTrip;
    }

    private static OffsetDateTime toOffsetDateTime(ServiceDayTime time, Instant startOfServiceDay, ZoneId zoneId) {
        return OffsetDateTime.ofInstant(startOfServiceDay.plusSeconds(time.getTotalSeconds()), zoneId);
    }

    public static StopTime map(org.naviqore.timetable.model.StopTime stopTime, LocalDate date) {
        return map(stopTime, date, null);
    }

    /**
     * Maps a stop time on a service day, see {@link #map(org.naviqore.timetable.model.Trip, LocalDate, TripUpdate)}.
     */
    public static StopTime map(org.naviqore.timetable.model.StopTime stopTime, LocalDate date,
                               @Nullable TripUpdate update) {
        return map(stopTime.trip(), date, update).getStopTimes().get(indexOf(stopTime));
    }

    // the position of a stop time in its trip, which may call at a stop more than once, but not at the same times
    private static int indexOf(org.naviqore.timetable.model.StopTime stopTime) {
        int index = stopTime.trip().getStopTimes().indexOf(stopTime);
        if (index < 0) {
            throw new IllegalArgumentException("Stop time is not one of its trip " + stopTime.trip().getId() + ".");
        }
        return index;
    }

    public static SearchIndex.SearchStrategy map(SearchType searchType) {
        return switch (searchType) {
            case STARTS_WITH -> SearchIndex.SearchStrategy.STARTS_WITH;
            case ENDS_WITH -> SearchIndex.SearchStrategy.ENDS_WITH;
            case CONTAINS -> SearchIndex.SearchStrategy.CONTAINS;
            case EXACT -> SearchIndex.SearchStrategy.EXACT;
        };
    }

    /**
     * Maps a connection between its departure and arrival time, with a first and a last mile leg if any, whose rides
     * take their trips from the given trips, which the connections of one query share.
     */
    public static Connection map(org.naviqore.raptor.Connection connection, @Nullable Leg firstMile,
                                 @Nullable Leg lastMile, OffsetDateTime departureTime, OffsetDateTime arrivalTime,
                                 Timetable schedule, RealtimeTrips realtimeTrips, Trips trips) {
        List<Leg> legs = new ArrayList<>();

        if (firstMile != null) {
            legs.addFirst(firstMile);
        }

        for (org.naviqore.raptor.Leg leg : connection.getLegs()) {
            legs.add(map(leg, schedule, realtimeTrips, trips));
        }

        if (lastMile != null) {
            legs.addLast(lastMile);
        }

        return new RaptorServiceConnection(legs, departureTime, arrivalTime);
    }

    public static Leg map(org.naviqore.raptor.Leg leg, Timetable schedule) {
        return map(leg, schedule, RealtimeTrips.NONE, new Trips());
    }

    private static Leg map(org.naviqore.raptor.Leg leg, Timetable schedule, RealtimeTrips realtimeTrips, Trips trips) {
        // a ride the router reports in several connections, as in those of an isoline, is mapped once
        if (leg.getType() != org.naviqore.raptor.Leg.Type.ROUTE) {
            return mapLeg(leg, schedule, realtimeTrips, trips);
        }

        Leg ride = trips.rides.get(leg);
        if (ride == null) {
            ride = mapLeg(leg, schedule, realtimeTrips, trips);
            trips.rides.put(leg, ride);
        }

        return ride;
    }

    private static Leg mapLeg(org.naviqore.raptor.Leg leg, Timetable schedule, RealtimeTrips realtimeTrips,
                              Trips trips) {
        int duration = (int) Duration.between(leg.getDepartureTime(), leg.getArrivalTime()).toSeconds();
        Stop sourceStop = map(Objects.requireNonNull(schedule.getStops().get(leg.getFromStopId())));
        Stop targetStop = map(Objects.requireNonNull(schedule.getStops().get(leg.getToStopId())));
        int distance = (int) Math.round(sourceStop.getCoordinate().distanceTo(targetStop.getCoordinate()));

        return switch (leg.getType()) {
            case WALK_TRANSFER ->
                    new RaptorServiceTransfer(distance, duration, leg.getDepartureTime(), leg.getArrivalTime(),
                            sourceStop, targetStop);
            case ROUTE -> createPublicTransitLeg(leg, schedule, realtimeTrips, distance, trips);
        };
    }

    public static QueryConfig map(ConnectionQueryConfig config) {
        return QueryConfig.builder()
                .maximumWalkDuration(config.getMaximumWalkDuration())
                .minimumTransferDuration(config.getMinimumTransferDuration())
                .maximumTransfers(config.getMaximumTransfers())
                // RAPTOR does not apply the maximum travel duration as expected by the query definition: it sets the
                // cutoff time when RAPTOR stops progressing, but to work as intended this would require starting the
                // journey immediately, which is not necessarily the case. Only a pass of a range query starts when its
                // connections leave, so the routing sets it for those alone.
                // Set this explicitly so the service's unbounded RAPTOR cutoff does not depend on QueryConfig default.
                .maximumTravelDuration(Integer.MAX_VALUE)
                .wheelchairAccessible(config.isWheelchairAccessible())
                .bikeAllowed(config.isBikeAllowed())
                .travelModes(map(config.getTravelModes()))
                .build();
    }

    public static org.naviqore.raptor.TimeType mapToRaptor(TimeType timeType) {
        return switch (timeType) {
            case DEPARTURE -> org.naviqore.raptor.TimeType.DEPARTURE;
            case ARRIVAL -> org.naviqore.raptor.TimeType.ARRIVAL;
        };
    }

    public static org.naviqore.timetable.type.TimeType mapToTimetable(TimeType timeType) {
        return switch (timeType) {
            case DEPARTURE -> org.naviqore.timetable.type.TimeType.DEPARTURE;
            case ARRIVAL -> org.naviqore.timetable.type.TimeType.ARRIVAL;
        };
    }

    public static EnumSet<org.naviqore.raptor.TravelMode> map(EnumSet<TravelMode> travelModes) {
        if (travelModes == null || travelModes.isEmpty()) {
            return EnumSet.allOf(org.naviqore.raptor.TravelMode.class);
        }

        EnumSet<org.naviqore.raptor.TravelMode> raptorTravelModes = EnumSet.noneOf(
                org.naviqore.raptor.TravelMode.class);
        for (TravelMode travelMode : travelModes) {
            raptorTravelModes.add(org.naviqore.raptor.TravelMode.valueOf(travelMode.name()));
        }

        return raptorTravelModes;
    }

    private static TravelMode map(org.naviqore.timetable.type.TravelMode travelMode) {
        return TravelMode.valueOf(travelMode.name());
    }

    public static Walk createWalk(int distance, int duration, WalkType walkType, OffsetDateTime departureTime,
                                  OffsetDateTime arrivalTime, GeoCoordinate sourceLocation,
                                  GeoCoordinate targetLocation, @Nullable Stop stop) {
        return new RaptorServiceWalk(distance, duration, walkType, departureTime, arrivalTime, sourceLocation,
                targetLocation, stop);
    }

    public static Transfer createTransfer(int distance, int duration, OffsetDateTime departureTime,
                                          OffsetDateTime arrivalTime, Stop sourceStop, Stop targetStop) {
        return new RaptorServiceTransfer(distance, duration, departureTime, arrivalTime, sourceStop, targetStop);
    }

    /**
     * Creates the ride of a leg on a trip of the timetable or on a realtime trip, whose stop times the leg's times are
     * those of on its service day.
     */
    private static PublicTransitLeg createPublicTransitLeg(org.naviqore.raptor.Leg leg, Timetable schedule,
                                                           RealtimeTrips realtimeTrips, int distance, Trips trips) {
        RealtimeTrips.RealtimeTrip realtimeTrip = realtimeTrips.getRealtimeTrip(leg.getTripId());
        org.naviqore.timetable.model.Trip timetableTrip;
        TripUpdate update = null;
        if (realtimeTrip == null) {
            timetableTrip = Objects.requireNonNull(schedule.getTrips().get(leg.getTripId()));
        } else {
            timetableTrip = realtimeTrip.trip();
            update = realtimeTrip.update();
        }
        List<? extends org.naviqore.timetable.model.StopTime> stopTimes = timetableTrip.getStopTimes();
        ZoneId zoneId = timetableTrip.getRoute().getAgency().timezone();
        Instant departureTime = leg.getDepartureTime().toInstant();
        int duration = (int) Duration.between(leg.getDepartureTime(), leg.getArrivalTime()).toSeconds();

        // find departure and arrival stop time in stop sequence of trip: the departure is a stop time at the from stop
        // that departs at the departure time of the leg on some service day, the arrival the first later stop time at
        // the to stop that arrives the duration of the leg later. Times are compared as instants, since on the day of a
        // DST change the time of a stop time is not the time on the clock. A realtime trip runs on its service day at
        // the times of its update.
        for (int departureIdx = 0; departureIdx < stopTimes.size(); departureIdx++) {
            if (!stopTimes.get(departureIdx).stop().getId().equals(leg.getFromStopId())) {
                continue;
            }

            ServiceDayTime departure = getDeparture(stopTimes, update, departureIdx);
            LocalDate serviceDay = getServiceDay(departure, departureTime, zoneId);
            if (!departure.toZonedDateTime(serviceDay, zoneId).toInstant().equals(departureTime)) {
                continue;
            }

            for (int arrivalIdx = departureIdx + 1; arrivalIdx < stopTimes.size(); arrivalIdx++) {
                boolean atToStop = stopTimes.get(arrivalIdx).stop().getId().equals(leg.getToStopId());
                // both times count the seconds from the start of the service day, so they differ by the duration
                ServiceDayTime arrival = getArrival(stopTimes, update, arrivalIdx);
                if (atToStop && arrival.getTotalSeconds() - departure.getTotalSeconds() == duration) {
                    // a trip of the timetable may have an update that expects it as scheduled
                    Trip trip = trips.get(timetableTrip, serviceDay,
                            realtimeTrips.getTripUpdate(timetableTrip.getId(), serviceDay).orElse(null));
                    return new RaptorServicePublicTransitLeg(distance, duration, trip,
                            trip.getStopTimes().get(departureIdx), trip.getStopTimes().get(arrivalIdx));
                }
            }
        }

        throw new IllegalStateException(
                String.format("Trip %s does not run from stop %s at %s to stop %s at %s", leg.getTripId(),
                        leg.getFromStopId(), leg.getDepartureTime(), leg.getToStopId(), leg.getArrivalTime()));
    }

    private static ServiceDayTime getDeparture(List<? extends org.naviqore.timetable.model.StopTime> stopTimes,
                                               @Nullable TripUpdate update, int position) {
        if (update == null) {
            return stopTimes.get(position).departure();
        }
        return update.stopTimeUpdates().get(position).departure();
    }

    private static ServiceDayTime getArrival(List<? extends org.naviqore.timetable.model.StopTime> stopTimes,
                                             @Nullable TripUpdate update, int position) {
        if (update == null) {
            return stopTimes.get(position).arrival();
        }
        return update.stopTimeUpdates().get(position).arrival();
    }

    /**
     * Gets the only service day on which the time can be the given instant; whether it is, the caller checks. The time
     * counts from "noon minus 12h" of its service day, so twelve hours after the instant minus the time is noon of that
     * day.
     */
    private static LocalDate getServiceDay(ServiceDayTime time, Instant instant, ZoneId zoneId) {
        return instant.minusSeconds(time.getTotalSeconds()).atZone(zoneId).plusHours(12).toLocalDate();
    }

    /**
     * Trips mapped for one query, each once per service day, since the many rides of an isoline's connections run on
     * few trips; and the rides mapped for it, each once, since the connections share most of them.
     */
    public static final class Trips {

        private final Map<TripOfServiceDay, Trip> trips = new HashMap<>();
        private final IdentityHashMap<org.naviqore.raptor.Leg, Leg> rides = new IdentityHashMap<>();

        private Trip get(org.naviqore.timetable.model.Trip trip, LocalDate serviceDay, @Nullable TripUpdate update) {
            return trips.computeIfAbsent(new TripOfServiceDay(trip.getId(), serviceDay),
                    _ -> map(trip, serviceDay, update));
        }

        private record TripOfServiceDay(String tripId, LocalDate serviceDay) {
        }
    }
}
