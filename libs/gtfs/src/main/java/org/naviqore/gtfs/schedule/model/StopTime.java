package org.naviqore.gtfs.schedule.model;

import org.naviqore.timetable.type.PickupDropOffType;
import org.naviqore.timetable.type.ServiceDayTime;

import java.util.OptionalInt;

/**
 * A stop time of a trip.
 * <p>
 * The pickup and the drop-off type are held in one byte, two bits each, and the stop sequence in a char, as a feed has
 * tens of millions of stop times: both fit in the padding of the record, so that they take no memory of their own.
 *
 * @param pickupAndDropOff   the pickup type in the two lowest bits, and the drop-off type in the two above.
 * @param packedStopSequence the stop sequence, or {@link #NO_STOP_SEQUENCE} if it is unknown or does not fit a char;
 *                           see {@link #stopSequence()}.
 */
public record StopTime(Stop stop, Trip trip, ServiceDayTime arrival, ServiceDayTime departure, byte pickupAndDropOff,
                       char packedStopSequence) implements Comparable<StopTime>, org.naviqore.timetable.model.StopTime {

    /**
     * The stop sequence of a stop time whose stop sequence is unknown, the smallest one that is not kept.
     */
    public static final char NO_STOP_SEQUENCE = Character.MAX_VALUE;

    private static final PickupDropOffType[] PICKUP_DROP_OFF_TYPES = PickupDropOffType.values();

    public StopTime {
        if (arrival.compareTo(departure) > 0) {
            throw new IllegalArgumentException("Arrival time must be before departure time.");
        }
    }

    /**
     * A stop time without its stop sequence, as before the record had it.
     */
    public StopTime(Stop stop, Trip trip, ServiceDayTime arrival, ServiceDayTime departure, byte pickupAndDropOff) {
        this(stop, trip, arrival, departure, pickupAndDropOff, NO_STOP_SEQUENCE);
    }

    /**
     * A stop time without its stop sequence, as before the record had it.
     */
    public StopTime(Stop stop, Trip trip, ServiceDayTime arrival, ServiceDayTime departure,
                    PickupDropOffType pickupType, PickupDropOffType dropOffType) {
        this(stop, trip, arrival, departure, pickupType, dropOffType, NO_STOP_SEQUENCE);
    }

    /**
     * @param stopSequence the stop sequence, which is unknown from {@link #NO_STOP_SEQUENCE} on.
     */
    public StopTime(Stop stop, Trip trip, ServiceDayTime arrival, ServiceDayTime departure,
                    PickupDropOffType pickupType, PickupDropOffType dropOffType, int stopSequence) {
        this(stop, trip, arrival, departure, encode(pickupType, dropOffType),
                stopSequence >= 0 && stopSequence < NO_STOP_SEQUENCE ? (char) stopSequence : NO_STOP_SEQUENCE);
    }

    @SuppressWarnings("EnumOrdinal") // packed into a byte to keep the many stop times small
    private static byte encode(PickupDropOffType pickupType, PickupDropOffType dropOffType) {
        return (byte) (pickupType.ordinal() | dropOffType.ordinal() << 2);
    }

    @Override
    public OptionalInt stopSequence() {
        return packedStopSequence == NO_STOP_SEQUENCE ? OptionalInt.empty() : OptionalInt.of(packedStopSequence);
    }

    @Override
    public PickupDropOffType pickupType() {
        return PICKUP_DROP_OFF_TYPES[pickupAndDropOff & 3];
    }

    @Override
    public PickupDropOffType dropOffType() {
        return PICKUP_DROP_OFF_TYPES[pickupAndDropOff >> 2 & 3];
    }

    /**
     * StopTimes are compared based on departures.
     */
    @Override
    public int compareTo(StopTime o) {
        return this.departure.compareTo(o.departure);
    }
}
