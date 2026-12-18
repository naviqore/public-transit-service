package org.naviqore.service.raptor;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.naviqore.raptor.QueryConfig;
import org.naviqore.service.*;
import org.naviqore.service.config.ConnectionQueryConfig;
import org.naviqore.service.raptor.convert.RealtimeTrips;
import org.naviqore.service.raptor.convert.TravelModeIndex;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.realtime.StopTimeUpdate;
import org.naviqore.timetable.realtime.TripUpdate;
import org.naviqore.timetable.type.AccessibilityInformation;
import org.naviqore.timetable.type.BikeInformation;
import org.naviqore.timetable.type.ServiceDayTime;
import org.naviqore.utils.search.SearchIndex;
import org.naviqore.utils.spatial.GeoCoordinate;

import java.time.*;
import java.time.zone.ZoneRules;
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
     * Maps a trip on a service day: as scheduled, and at the times its realtime update expects, if it has one that
     * day.
     */
    static Trip map(org.naviqore.timetable.model.Trip trip, LocalDate date, @Nullable TripUpdate update) {
        // create stop times, counted from the start of the service day, which is the same for all of them
        ZoneId zoneId = trip.getRoute().getAgency().timezone();
        Instant startOfServiceDay = START_OF_SERVICE_DAY.toZonedDateTime(date, zoneId).toInstant();
        List<? extends org.naviqore.timetable.model.StopTime> scheduledStopTimes = trip.getStopTimes();
        // a canceled trip is expected at no times
        List<StopTimeUpdate> stopTimeUpdates = update == null || update.canceled() ? null : update.stopTimeUpdates();
        List<RaptorServiceStopTime> stopTimes = new ArrayList<>(scheduledStopTimes.size());
        for (int i = 0; i < scheduledStopTimes.size(); i++) {
            org.naviqore.timetable.model.StopTime stopTime = scheduledStopTimes.get(i);
            OffsetDateTime arrival = toOffsetDateTime(stopTime.arrival(), startOfServiceDay, zoneId);
            OffsetDateTime departure = toOffsetDateTime(stopTime.departure(), startOfServiceDay, zoneId);
            if (stopTimeUpdates != null) {
                // a stop the update has no data for is expected at no times
                StopTimeUpdate stopTimeUpdate = stopTimeUpdates.get(i);
                boolean expected = !stopTimeUpdate.noData();
                stopTimes.add(new RaptorServiceStopTime(map(stopTime.stop()), arrival, departure,
                        expected ? toOffsetDateTime(stopTimeUpdate.arrival(), startOfServiceDay, zoneId) : null,
                        expected ? toOffsetDateTime(stopTimeUpdate.departure(), startOfServiceDay, zoneId) : null,
                        stopTimeUpdate.skipped()));
            } else {
                stopTimes.add(new RaptorServiceStopTime(map(stopTime.stop()), arrival, departure, null, null, false));
            }
        }

        // initialize trip, needs a cast to stop times from stop time impl (list)
        RaptorServiceTrip raptorServiceTrip = new RaptorServiceTrip(trip.getId(), trip.getHeadSign(),
                map(trip.getRoute()), stopTimes.stream().map(stopTime -> (StopTime) stopTime).toList(),
                trip.getBikesAllowed() == BikeInformation.ALLOWED,
                trip.getWheelchairAccessible() == AccessibilityInformation.ACCESSIBLE, update != null,
                update != null && update.canceled(), zoneId);

        // set trip on stop times
        stopTimes.forEach(stopTime -> stopTime.setTrip(raptorServiceTrip));

        return raptorServiceTrip;
    }

    private static OffsetDateTime toOffsetDateTime(ServiceDayTime time, Instant startOfServiceDay, ZoneId zoneId) {
        return OffsetDateTime.ofInstant(startOfServiceDay.plusSeconds(time.getTotalSeconds()), zoneId);
    }

    /**
     * Maps a stop time on a service day, as the call of its trip it is: the stop time itself, else the one call alike,
     * as a timetable may give a stop time as an object of its own, which need not be equal to the one of its trip. A
     * call alike is at the same stop at the same times, with the same pickup and drop-off, and of the same stop
     * sequence, else of one that only one of the two knows.
     *
     * @throws IllegalArgumentException if the stop time is no call of its trip, nor alike exactly one, as one of a trip
     *                                  calling at its stop more than once at the same times, without its stop
     *                                  sequence.
     */
    public static StopTime map(org.naviqore.timetable.model.StopTime stopTime, LocalDate date) {
        return map(stopTime, date, null);
    }

    /**
     * Maps a stop time on a service day, see {@link #map(org.naviqore.timetable.model.StopTime, LocalDate)} and
     * {@link #map(org.naviqore.timetable.model.Trip, LocalDate, TripUpdate)}.
     */
    static StopTime map(org.naviqore.timetable.model.StopTime stopTime, LocalDate date, @Nullable TripUpdate update) {
        return map(stopTime.trip(), date, update).getStopTimes().get(indexOf(stopTime));
    }

    // the position of a stop time in its trip, see map: of the calls alike, the one of the same stop sequence, else the
    // one whose stop sequence only one of the two knows, but none of another known one
    @SuppressWarnings("ReferenceEquality")
    private static int indexOf(org.naviqore.timetable.model.StopTime stopTime) {
        List<? extends org.naviqore.timetable.model.StopTime> stopTimes = stopTime.trip().getStopTimes();
        for (int i = 0; i < stopTimes.size(); i++) {
            if (stopTimes.get(i) == stopTime) {
                return i;
            }
        }

        OptionalInt stopSequence = stopTime.stopSequence();
        List<Integer> sameSequence = new ArrayList<>();
        List<Integer> unknownSequence = new ArrayList<>();
        for (int i = 0; i < stopTimes.size(); i++) {
            org.naviqore.timetable.model.StopTime call = stopTimes.get(i);
            if (!isAlike(call, stopTime)) {
                continue;
            }
            OptionalInt callSequence = call.stopSequence();
            if (stopSequence.isPresent() && stopSequence.equals(callSequence)) {
                sameSequence.add(i);
            } else if (stopSequence.isEmpty() || callSequence.isEmpty()) {
                unknownSequence.add(i);
            }
        }
        List<Integer> calls = sameSequence.isEmpty() ? unknownSequence : sameSequence;
        if (calls.size() != 1) {
            String relation = calls.isEmpty() ? "is no call of" : "is alike several calls of";
            throw new IllegalArgumentException(
                    String.format("Stop time %s its trip %s.", relation, stopTime.trip().getId()));
        }
        return calls.getFirst();
    }

    // whether two stop times are a call at the same stop, at the same times, with the same pickup and drop-off
    private static boolean isAlike(org.naviqore.timetable.model.StopTime stopTime,
                                   org.naviqore.timetable.model.StopTime other) {
        boolean sameStop = stopTime.stop().getId().equals(other.stop().getId());
        boolean sameArrival = stopTime.arrival().equals(other.arrival());
        boolean sameDeparture = stopTime.departure().equals(other.departure());
        boolean samePickup = stopTime.pickupType() == other.pickupType();
        boolean sameDropOff = stopTime.dropOffType() == other.dropOffType();
        return sameStop && sameArrival && sameDeparture && samePickup && sameDropOff;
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
     * Maps a connection whose rides have no realtime update, as a service without realtime updates routes them.
     */
    public static Connection map(org.naviqore.raptor.Connection connection, @Nullable Leg firstMile,
                                 @Nullable Leg lastMile, OffsetDateTime departureTime, OffsetDateTime arrivalTime,
                                 Timetable schedule, Trips trips) {
        return map(connection, firstMile, lastMile, departureTime, arrivalTime, schedule, RealtimeTrips.NONE, trips);
    }

    /**
     * Maps a connection between its departure and arrival time, with a first and a last mile leg if any, whose rides
     * take their trips from the given trips, which the connections of one query share.
     * <p>
     * The connection is routed at the expected times of the rides with a realtime update, so its walks and its own
     * times are at their expected times where their ride has one: each is as much later than scheduled as its ride, see
     * {@link Connection}.
     */
    public static Connection map(org.naviqore.raptor.Connection connection, @Nullable Leg firstMile,
                                 @Nullable Leg lastMile, OffsetDateTime departureTime, OffsetDateTime arrivalTime,
                                 Timetable schedule, RealtimeTrips realtimeTrips, Trips trips) {
        List<Leg> legs = new ArrayList<>();
        for (org.naviqore.raptor.Leg leg : connection.getLegs()) {
            legs.add(map(leg, schedule, realtimeTrips, trips));
        }

        // the miles at the ends and the times of the connection are those of the first and the last ride, as much
        // earlier and later, at the offset of the ride, which on the day the clocks change may not be their own
        PublicTransitLeg firstRide = getRide(legs, 0, true);
        PublicTransitLeg lastRide = getRide(legs, legs.size() - 1, false);
        ZoneId departureZoneId = firstRide == null ? null : getZoneId(firstRide, departureTime);
        ZoneId arrivalZoneId = lastRide == null ? null : getZoneId(lastRide, arrivalTime);
        if (firstMile != null) {
            legs.addFirst(atOffsetsOf(firstMile, departureZoneId));
        }
        if (lastMile != null) {
            legs.addLast(atOffsetsOf(lastMile, arrivalZoneId));
        }
        OffsetDateTime departure = atOffsetOf(departureTime, departureZoneId);
        OffsetDateTime arrival = atOffsetOf(arrivalTime, arrivalZoneId);

        // without a ride with a realtime update, nothing is expected otherwise than scheduled; an isoline maps tens of
        // thousands of connections, mostly without one
        if (!hasRealtimeRide(legs)) {
            return new RaptorServiceConnection(legs, departure, arrival, null, null);
        }

        Shift departureShift = firstRide == null ? null : getDepartureShift(firstRide);
        Shift arrivalShift = lastRide == null ? null : getArrivalShift(lastRide);

        List<Leg> scheduledLegs = new ArrayList<>(legs.size());
        for (int i = 0; i < legs.size(); i++) {
            scheduledLegs.add(atScheduledTimes(legs, i));
        }

        return new RaptorServiceConnection(scheduledLegs,
                departureShift == null ? departure : departureShift.toScheduled(departure),
                arrivalShift == null ? arrival : arrivalShift.toScheduled(arrival),
                departureShift == null ? null : departure, arrivalShift == null ? null : arrival);
    }

    /**
     * Gets a time at the offset of a zone then, or the time itself without a zone.
     */
    static OffsetDateTime atOffsetOf(OffsetDateTime time, @Nullable ZoneId zoneId) {
        if (zoneId == null) {
            return time;
        }
        ZoneOffset offset = zoneId.getRules().getOffset(time.toInstant());
        return offset.equals(time.getOffset()) ? time : time.withOffsetSameInstant(offset);
    }

    // a mile at the offsets of the zone of the ride that times it
    private static Leg atOffsetsOf(Leg mile, @Nullable ZoneId zoneId) {
        if (zoneId == null) {
            return mile;
        }
        return switch (mile) {
            case RaptorServiceWalk walk -> walk.atOffsetsOf(zoneId);
            case RaptorServiceTransfer transfer -> transfer.atOffsetsOf(zoneId);
            default -> mile;
        };
    }

    private static boolean hasRealtimeRide(List<Leg> legs) {
        for (Leg leg : legs) {
            if (leg instanceof PublicTransitLeg ride && ride.getTrip().isRealtime()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Gets a leg of a connection at its scheduled times: a walk as much earlier than its times as the ride that times
     * it is expected later, if that ride has a realtime update, and a ride as it is.
     */
    private static Leg atScheduledTimes(List<Leg> legs, int index) {
        Leg leg = legs.get(index);
        if (leg instanceof PublicTransitLeg) {
            return leg;
        }

        Shift shift = getWalkShift(legs, index);
        if (shift == null) {
            return leg;
        }

        return switch (leg) {
            case RaptorServiceWalk walk -> walk.expectedLaterBy(shift);
            case RaptorServiceTransfer transfer -> transfer.expectedLaterBy(shift);
            default -> throw new IllegalStateException("Unexpected leg " + leg);
        };
    }

    /**
     * Gets how much later than scheduled the ride that times a walk is expected: the ride before the walk, if the walk
     * leaves as it arrives, the walks between them included, else the ride after the walk, if the walk reaches it as it
     * departs, else the nearest ride before the walk, or after it if there is none.
     *
     * @return the shift, or null if that ride has no realtime update or there is no ride
     */
    private static @Nullable Shift getWalkShift(List<Leg> legs, int index) {
        for (int i = index; i > 0 && isWithoutWait(legs.get(i - 1), legs.get(i)); i--) {
            if (legs.get(i - 1) instanceof PublicTransitLeg ride) {
                return getArrivalShift(ride);
            }
        }
        for (int i = index; i < legs.size() - 1 && isWithoutWait(legs.get(i), legs.get(i + 1)); i++) {
            if (legs.get(i + 1) instanceof PublicTransitLeg ride) {
                return getDepartureShift(ride);
            }
        }

        PublicTransitLeg before = getRide(legs, index, false);
        if (before != null) {
            return getArrivalShift(before);
        }
        PublicTransitLeg after = getRide(legs, index, true);
        return after == null ? null : getDepartureShift(after);
    }

    // whether a leg follows another without a wait, at the times they are routed at: a ride at its expected times
    private static boolean isWithoutWait(Leg leg, Leg next) {
        OffsetDateTime arrival = switch (leg) {
            case PublicTransitLeg ride ->
                    ride.getArrival().getExpectedArrivalTime().orElse(ride.getArrival().getArrivalTime());
            case Walk walk -> walk.getArrivalTime();
            case Transfer transfer -> transfer.getArrivalTime();
            default -> throw new IllegalStateException("Unexpected leg " + leg);
        };
        OffsetDateTime departure = switch (next) {
            case PublicTransitLeg ride ->
                    ride.getDeparture().getExpectedDepartureTime().orElse(ride.getDeparture().getDepartureTime());
            case Walk walk -> walk.getDepartureTime();
            case Transfer transfer -> transfer.getDepartureTime();
            default -> throw new IllegalStateException("Unexpected leg " + next);
        };
        return arrival.isEqual(departure);
    }

    /**
     * Gets the nearest ride of the legs from an index on, after it or before it.
     *
     * @return the ride, or null if there is none
     */
    private static @Nullable PublicTransitLeg getRide(List<Leg> legs, int index, boolean after) {
        for (int i = index; i >= 0 && i < legs.size(); i += after ? 1 : -1) {
            if (legs.get(i) instanceof PublicTransitLeg ride) {
                return ride;
            }
        }
        return null;
    }

    // how much later than scheduled a ride is expected to depart, or null if it has no expected departure
    private static @Nullable Shift getDepartureShift(PublicTransitLeg ride) {
        StopTime departure = ride.getDeparture();
        return departure.getExpectedDepartureTime()
                .map(expected -> new Shift(Duration.between(departure.getDepartureTime(), expected),
                        getZoneId(ride, departure.getDepartureTime())))
                .orElse(null);
    }

    // how much later than scheduled a ride is expected to arrive, or null if it has no expected arrival
    private static @Nullable Shift getArrivalShift(PublicTransitLeg ride) {
        StopTime arrival = ride.getArrival();
        return arrival.getExpectedArrivalTime()
                .map(expected -> new Shift(Duration.between(arrival.getArrivalTime(), expected),
                        getZoneId(ride, arrival.getArrivalTime())))
                .orElse(null);
    }

    // the zone whose clock gives the times of a ride, else the offset of one of its times
    private static ZoneId getZoneId(PublicTransitLeg ride, OffsetDateTime time) {
        return ride.getTrip() instanceof RaptorServiceTrip trip ? trip.getZoneId() : time.getOffset();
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

    /**
     * Maps the config of a query to the config of the router.
     *
     * @param config          the config of the query.
     * @param travelModeIndex the travel modes of the timetable, numbered as the router numbers them.
     * @return the config of the router.
     * @throws IllegalArgumentException if the config chooses a travel mode the routes with trips do not have.
     */
    public static QueryConfig map(ConnectionQueryConfig config, TravelModeIndex travelModeIndex) {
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
                .travelModes(travelModeIndex.getMask(config.getTravelModes()))
                .realtime(config.getRealtimeMode() == RealtimeMode.REALTIME)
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

    public static TravelMode map(org.naviqore.timetable.type.TravelMode travelMode) {
        return new TravelMode(travelMode.id(), travelMode.name(),
                TravelModeCategory.valueOf(travelMode.category().name()));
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
        // a trip calling at a stop twice may be there at the same time twice, as a realtime update may have it at a
        // stop it skips; the ride then is between calls that serve its stops, else it ends or starts at a call the trip
        // does not skip, as staying on board into the next trip of the vehicle rides on from a call that lets no one
        // alight, and staying on board from the trip before rides on from one that picks up no one; else any calls
        for (RideCalls calls : RideCalls.IN_ORDER) {
            PublicTransitLeg ride = createPublicTransitLeg(leg, realtimeTrips, distance, trips, timetableTrip, update,
                    calls.boarding(), calls.alighting());
            if (ride != null) {
                return ride;
            }
        }

        throw new IllegalStateException(
                String.format("Trip %s does not run from stop %s at %s to stop %s at %s", leg.getTripId(),
                        leg.getFromStopId(), leg.getDepartureTime(), leg.getToStopId(), leg.getArrivalTime()));
    }

    /**
     * Creates the ride of a leg from a call of its trip of a kind to a call of a kind, or null if the trip has no such
     * calls at the times of the leg: the departure is a call at the from stop that departs at the departure time of the
     * leg on some service day, the arrival the first later call at the to stop that arrives the duration of the leg
     * later. Times are compared as instants, since on the day of a DST change the time of a stop time is not the time
     * on the clock. A realtime trip runs on its service day at the times of its update.
     */
    private static @Nullable PublicTransitLeg createPublicTransitLeg(org.naviqore.raptor.Leg leg,
                                                                     RealtimeTrips realtimeTrips, int distance,
                                                                     Trips trips,
                                                                     org.naviqore.timetable.model.Trip timetableTrip,
                                                                     @Nullable TripUpdate update, Calls boarding,
                                                                     Calls alighting) {
        List<? extends org.naviqore.timetable.model.StopTime> stopTimes = timetableTrip.getStopTimes();
        ZoneId zoneId = timetableTrip.getRoute().getAgency().timezone();
        Instant departureTime = leg.getDepartureTime().toInstant();
        int duration = (int) Duration.between(leg.getDepartureTime(), leg.getArrivalTime()).toSeconds();

        for (int departureIdx = 0; departureIdx < stopTimes.size(); departureIdx++) {
            if (!stopTimes.get(departureIdx).stop().getId().equals(leg.getFromStopId()) || !boarding.boards(stopTimes,
                    update, departureIdx)) {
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
                boolean afterDuration = arrival.getTotalSeconds() - departure.getTotalSeconds() == duration;
                if (atToStop && afterDuration && alighting.alights(stopTimes, update, arrivalIdx)) {
                    // a trip of the timetable may have an update that expects it as scheduled
                    Trip trip = trips.get(timetableTrip, serviceDay,
                            realtimeTrips.getTripUpdate(timetableTrip.getId(), serviceDay).orElse(null));
                    return new RaptorServicePublicTransitLeg(distance, duration, trip,
                            trip.getStopTimes().get(departureIdx), trip.getStopTimes().get(arrivalIdx));
                }
            }
        }

        return null;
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
     * The calls of a trip a ride may start or end at, from the calls that serve the stop to any call.
     */
    private enum Calls {

        SERVED,
        NOT_SKIPPED,
        ANY;

        private static boolean isSkipped(@Nullable TripUpdate update, int position) {
            return update != null && update.stopTimeUpdates().get(position).skipped();
        }

        boolean boards(List<? extends org.naviqore.timetable.model.StopTime> stopTimes, @Nullable TripUpdate update,
                       int position) {
            return switch (this) {
                case SERVED -> !isSkipped(update, position) && stopTimes.get(position).pickupType().isPossible();
                case NOT_SKIPPED -> !isSkipped(update, position);
                case ANY -> true;
            };
        }

        boolean alights(List<? extends org.naviqore.timetable.model.StopTime> stopTimes, @Nullable TripUpdate update,
                        int position) {
            return switch (this) {
                case SERVED -> !isSkipped(update, position) && stopTimes.get(position).dropOffType().isPossible();
                case NOT_SKIPPED -> !isSkipped(update, position);
                case ANY -> true;
            };
        }
    }

    /**
     * The calls a ride may start at and those it may end at, in the order they are tried in.
     */
    private record RideCalls(Calls boarding, Calls alighting) {

        private static final List<RideCalls> IN_ORDER = List.of(new RideCalls(Calls.SERVED, Calls.SERVED),
                new RideCalls(Calls.SERVED, Calls.NOT_SKIPPED), new RideCalls(Calls.NOT_SKIPPED, Calls.SERVED),
                new RideCalls(Calls.NOT_SKIPPED, Calls.NOT_SKIPPED), new RideCalls(Calls.ANY, Calls.ANY));

    }

    /**
     * How much later than scheduled a ride is expected, and the zone whose clock gives its times, to give the times of
     * a walk or connection it times as scheduled: as much earlier, at the offset of that clock then, which on the day
     * the clocks change may differ from the offset at the expected time.
     */
    record Shift(Duration duration, ZoneId zoneId) {

        OffsetDateTime toScheduled(OffsetDateTime time) {
            OffsetDateTime scheduled = time.minus(duration);
            ZoneRules rules = zoneId.getRules();
            // a time at the offset of another zone, as an end of a walk between rides of two zones, keeps it
            if (!rules.getOffset(time.toInstant()).equals(time.getOffset())) {
                return scheduled;
            }
            return scheduled.withOffsetSameInstant(rules.getOffset(scheduled.toInstant()));
        }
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
