package org.naviqore.gtfs.schedule.model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.naviqore.timetable.type.AccessibilityInformation;
import org.naviqore.timetable.type.BikeInformation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

@RequiredArgsConstructor
@Getter
public final class Trip implements Comparable<Trip>, Initializable, org.naviqore.timetable.model.Trip {

    // the order of the stop times of a trip: by departure, and those that depart at the same time by stop sequence, as
    // a file may give them in another order, else in the order they were added
    static final Comparator<StopTime> ORDER = Comparator.<StopTime>naturalOrder()
            .thenComparingInt(StopTime::packedStopSequence);

    private final String id;
    private final Route route;
    private final Calendar calendar;
    private final String headSign;
    private final AccessibilityInformation wheelchairAccessible;
    private final BikeInformation bikesAllowed;
    private List<StopTime> stopTimes = new ArrayList<>();

    void addStopTime(StopTime stopTime) {
        stopTimes.add(stopTime);
    }

    @Override
    public void initialize() {
        stopTimes.sort(ORDER);
        stopTimes = List.copyOf(stopTimes);
    }

    @Override
    public int compareTo(Trip o) {
        return this.stopTimes.getFirst().compareTo(o.stopTimes.getFirst());
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) return true;
        if (obj == null || obj.getClass() != this.getClass()) return false;
        var that = (Trip) obj;
        return Objects.equals(this.id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(id);
    }

    @Override
    public String toString() {
        return "Trip[" + "id=" + id + ", " + "route=" + route + ", " + "calendar=" + calendar + ']';
    }

}
