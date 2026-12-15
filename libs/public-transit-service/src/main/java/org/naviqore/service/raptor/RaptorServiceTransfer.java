package org.naviqore.service.raptor;

import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import org.jspecify.annotations.Nullable;
import org.naviqore.service.LegType;
import org.naviqore.service.LegVisitor;
import org.naviqore.service.Stop;
import org.naviqore.service.Transfer;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;

@Getter
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = false)
public class RaptorServiceTransfer extends RaptorServiceLeg implements Transfer {

    private final OffsetDateTime departureTime;
    private final OffsetDateTime arrivalTime;
    @Getter(AccessLevel.NONE)
    private final @Nullable OffsetDateTime expectedDepartureTime;
    @Getter(AccessLevel.NONE)
    private final @Nullable OffsetDateTime expectedArrivalTime;
    private final Stop sourceStop;
    private final Stop targetStop;

    RaptorServiceTransfer(int distance, int duration, OffsetDateTime departureTime, OffsetDateTime arrivalTime,
                          Stop sourceStop, Stop targetStop) {
        this(distance, duration, departureTime, arrivalTime, null, null, sourceStop, targetStop);
    }

    private RaptorServiceTransfer(int distance, int duration, OffsetDateTime departureTime, OffsetDateTime arrivalTime,
                                  @Nullable OffsetDateTime expectedDepartureTime,
                                  @Nullable OffsetDateTime expectedArrivalTime, Stop sourceStop, Stop targetStop) {
        super(LegType.WALK, distance, duration);
        this.departureTime = departureTime;
        this.arrivalTime = arrivalTime;
        this.expectedDepartureTime = expectedDepartureTime;
        this.expectedArrivalTime = expectedArrivalTime;
        this.sourceStop = sourceStop;
        this.targetStop = targetStop;
    }

    /**
     * Gets the transfer at its expected times, which are its times, and at its scheduled times, which are as much
     * earlier as the ride that times it is expected later.
     */
    RaptorServiceTransfer expectedLaterBy(Duration shift) {
        return new RaptorServiceTransfer(getDistance(), getDuration(), departureTime.minus(shift),
                arrivalTime.minus(shift), departureTime, arrivalTime, sourceStop, targetStop);
    }

    @Override
    public Optional<OffsetDateTime> getExpectedDepartureTime() {
        return Optional.ofNullable(expectedDepartureTime);
    }

    @Override
    public Optional<OffsetDateTime> getExpectedArrivalTime() {
        return Optional.ofNullable(expectedArrivalTime);
    }

    @Override
    public <T> T accept(LegVisitor<T> visitor) {
        return visitor.visit(this);
    }

}
