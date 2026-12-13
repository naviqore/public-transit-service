package org.naviqore.service.raptor;

import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import org.jspecify.annotations.Nullable;
import org.naviqore.service.*;
import org.naviqore.utils.spatial.GeoCoordinate;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Optional;

@Getter
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = false)
public class RaptorServiceWalk extends RaptorServiceLeg implements Walk {

    private final WalkType walkType;
    private final OffsetDateTime departureTime;
    private final OffsetDateTime arrivalTime;
    @Getter(AccessLevel.NONE)
    private final @Nullable OffsetDateTime expectedDepartureTime;
    @Getter(AccessLevel.NONE)
    private final @Nullable OffsetDateTime expectedArrivalTime;
    private final GeoCoordinate sourceLocation;
    private final GeoCoordinate targetLocation;
    @Getter(AccessLevel.NONE)
    @Nullable
    private final Stop stop;

    /**
     * Create a first or last mile walk between a stop and a location.
     */
    RaptorServiceWalk(int distance, int duration, WalkType walkType, OffsetDateTime departureTime,
                      OffsetDateTime arrivalTime, GeoCoordinate sourceLocation, GeoCoordinate targetLocation,
                      @Nullable Stop stop) {
        this(distance, duration, walkType, departureTime, arrivalTime, null, null, sourceLocation, targetLocation,
                stop);
    }

    private RaptorServiceWalk(int distance, int duration, WalkType walkType, OffsetDateTime departureTime,
                              OffsetDateTime arrivalTime, @Nullable OffsetDateTime expectedDepartureTime,
                              @Nullable OffsetDateTime expectedArrivalTime, GeoCoordinate sourceLocation,
                              GeoCoordinate targetLocation, @Nullable Stop stop) {
        super(LegType.WALK, distance, duration);
        this.walkType = walkType;
        this.departureTime = departureTime;
        this.arrivalTime = arrivalTime;
        this.expectedDepartureTime = expectedDepartureTime;
        this.expectedArrivalTime = expectedArrivalTime;
        this.sourceLocation = sourceLocation;
        this.targetLocation = targetLocation;
        this.stop = stop;
    }

    /**
     * Create a direct walk between two locations.
     */
    RaptorServiceWalk(int distance, int duration, OffsetDateTime departureTime, OffsetDateTime arrivalTime,
                      GeoCoordinate sourceLocation, GeoCoordinate targetLocation) {
        this(distance, duration, WalkType.DIRECT, departureTime, arrivalTime, sourceLocation, targetLocation, null);
    }

    /**
     * Gets the walk at its expected times, which are its times, and at its scheduled times, which are as much earlier
     * as the ride that times it is expected later.
     */
    RaptorServiceWalk expectedLaterBy(TypeMapper.Shift shift) {
        return new RaptorServiceWalk(getDistance(), getDuration(), walkType, shift.toScheduled(departureTime),
                shift.toScheduled(arrivalTime), departureTime, arrivalTime, sourceLocation, targetLocation, stop);
    }

    /**
     * Gets the walk at the offsets of a zone at its times, as a mile timed by a ride of the zone, which keeps it if
     * they are its offsets.
     */
    RaptorServiceWalk atOffsetsOf(ZoneId zoneId) {
        OffsetDateTime departure = TypeMapper.atOffsetOf(departureTime, zoneId);
        OffsetDateTime arrival = TypeMapper.atOffsetOf(arrivalTime, zoneId);
        if (departure.equals(departureTime) && arrival.equals(arrivalTime)) {
            return this;
        }
        return new RaptorServiceWalk(getDistance(), getDuration(), walkType, departure, arrival, expectedDepartureTime,
                expectedArrivalTime, sourceLocation, targetLocation, stop);
    }

    @Override
    public <T> T accept(LegVisitor<T> visitor) {
        return visitor.visit(this);
    }

    @Override
    public Optional<Stop> getStop() {
        return Optional.ofNullable(stop);
    }

    @Override
    public Optional<OffsetDateTime> getExpectedDepartureTime() {
        return Optional.ofNullable(expectedDepartureTime);
    }

    @Override
    public Optional<OffsetDateTime> getExpectedArrivalTime() {
        return Optional.ofNullable(expectedArrivalTime);
    }

}
