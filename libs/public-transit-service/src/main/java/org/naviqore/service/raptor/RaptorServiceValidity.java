package org.naviqore.service.raptor;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.ToString;
import org.jspecify.annotations.Nullable;
import org.naviqore.service.Validity;
import org.naviqore.timetable.model.Timetable;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;

@Getter
@ToString
class RaptorServiceValidity implements Validity {

    private final LocalDate startDate;
    private final LocalDate endDate;
    // the time zone of all routes with trips, null if they have several: a time is dated in it, as the router, which
    // knows only the routes with trips, dates a query
    @Getter(AccessLevel.NONE)
    private final @Nullable ZoneId zoneId;

    public RaptorServiceValidity(Timetable schedule) {
        this.startDate = schedule.getStartDate();
        this.endDate = schedule.getEndDate();
        ZoneId[] zoneIds = schedule.getRoutes()
                .values()
                .stream()
                .filter(route -> !route.getTrips().isEmpty())
                .map(route -> route.getAgency().timezone())
                .distinct()
                .toArray(ZoneId[]::new);
        this.zoneId = zoneIds.length == 1 ? zoneIds[0] : null;
    }

    @Override
    public boolean isWithin(LocalDate date) {
        return !date.isBefore(startDate) && !date.isAfter(endDate);
    }

    @Override
    public boolean isWithin(OffsetDateTime dateTime) {
        return isWithin(zoneId == null ? dateTime.toLocalDate() : dateTime.atZoneSameInstant(zoneId).toLocalDate());
    }

}
