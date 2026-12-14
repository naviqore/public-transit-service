package org.naviqore.gtfs.realtime;

import com.google.transit.realtime.GtfsRealtime;
import com.google.transit.realtime.GtfsRealtime.TripDescriptor.ScheduleRelationship;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.naviqore.timetable.model.StopTime;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.model.Trip;
import org.naviqore.timetable.realtime.RealtimeUpdate;
import org.naviqore.timetable.realtime.StopTimeUpdate;
import org.naviqore.timetable.realtime.TripUpdate;
import org.naviqore.timetable.type.ServiceDayTime;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * A reader for the trip updates of a GTFS Realtime feed, in its protocol buffer format, against the timetable of the
 * GTFS schedule the feed refers to.
 * <p>
 * According to the <a href="https://gtfs.org/documentation/realtime/reference/">GTFS Realtime Reference</a>, a feed is
 * read as a full dataset: the trip updates it holds replace those before, and the trips it does not name run as
 * scheduled. A trip update of a scheduled trip is read into the times the trip is expected at its stops on its service
 * day (see {@link ExpectedStopTimes}), one of a canceled trip into its cancellation, and one of a deleted trip into its
 * deletion, a cancellation that is not shown. Trips the feed adds, duplicates or replaces, and its vehicle positions
 * and alerts, are not read.
 * <p>
 * The service day of a trip update is its start date, on which the trip has to run, and its start time, if given, the
 * first departure of the trip. Some feeds give the calendar date of the start instead, with its time of day: for a trip
 * that leaves after midnight of its service day, the start date is a day after it and the start time a day earlier than
 * the departure, so the service day is the start date moved by the days between the two. Without a start date, the
 * service day is the day, of those around the first time the update gives for a stop, on which the trip runs closest to
 * that time; an update that gives no time, as it cancels the trip or gives delays only, is of the day on which the trip
 * runs closest to the time of the feed.
 * <p>
 * A trip update that cannot be applied to the timetable, as its trip is unknown or does not run on its service day, or
 * its times are of another day, such as with a start date a day late or early, is left out, and the reader logs how
 * many were left out for which reason and warns of those with times of another day. If most trip updates name trips the
 * timetable does not have, the feed likely refers to another version of the GTFS schedule, and the reader warns of
 * that; a feed whose header names another version than the feed_version of the timetable it refuses, as it does a feed
 * without the time of its header or with one out of range.
 */
@Slf4j
public class GtfsRealtimeReader {

    private static final int SECONDS_IN_DAY = ServiceDayTime.HOURS_IN_DAY * ServiceDayTime.SECONDS_IN_HOUR;
    // how far from the time of the feed the first time of an update without a start date may be, so that it tells the
    // service day of the update, as the update of a trip of the day before is about a day from it
    private static final long MAXIMUM_FIRST_TIME_DISTANCE = Duration.ofDays(2).toSeconds();
    // the latest time of a feed, the end of the year 9999, in seconds since the epoch
    private static final long MAXIMUM_TIMESTAMP = Instant.parse("9999-12-31T23:59:59Z").getEpochSecond();
    // the relationships of a trip that does not run; the deprecated ADDED is unsupported, as are NEW and the others
    private static final Set<ScheduleRelationship> CANCELLATIONS = EnumSet.of(ScheduleRelationship.CANCELED,
            ScheduleRelationship.DELETED);

    private static @Nullable LocalDate parseDate(String date) {
        try {
            return LocalDate.parse(date, DateTimeFormatter.BASIC_ISO_DATE);
        } catch (DateTimeParseException _) {
            return null;
        }
    }

    // the seconds of a time of a service day, which may be past 24:00:00, or null if it is not one
    private static @Nullable Integer parseTime(String time) {
        try {
            return ServiceDayTime.parse(time).getTotalSeconds();
        } catch (IllegalArgumentException _) {
            return null;
        }
    }

    /**
     * Gets the service day of a trip update, or null if the trip does not run on it. Without a start date, it is the
     * day the trip runs closest to the first time the update gives for a stop, or to the time of the feed if it gives
     * none.
     */
    private static @Nullable LocalDate getServiceDay(GtfsRealtime.TripUpdate tripUpdate, Trip trip,
                                                     OptionalLong firstTime, Instant timestamp) {
        GtfsRealtime.TripDescriptor descriptor = tripUpdate.getTrip();
        int firstDeparture = trip.getStopTimes().getFirst().departure().getTotalSeconds();
        if (!descriptor.hasStartDate()) {
            return getNearestServiceDay(trip,
                    firstTime.isPresent() ? Instant.ofEpochSecond(firstTime.getAsLong()) : timestamp);
        }

        LocalDate startDate = parseDate(descriptor.getStartDate());
        if (startDate == null) {
            return null;
        }

        LocalDate serviceDay = startDate;
        if (descriptor.hasStartTime()) {
            Integer startTime = parseTime(descriptor.getStartTime());
            if (startTime == null || (firstDeparture - startTime) % SECONDS_IN_DAY != 0) {
                return null;
            }
            serviceDay = startDate.minusDays((firstDeparture - startTime) / SECONDS_IN_DAY);
        } else if (!trip.getCalendar().isServiceAvailable(startDate) && firstDeparture >= SECONDS_IN_DAY) {
            // the calendar date of the start of a trip that leaves after midnight of its service day
            serviceDay = startDate.minusDays(firstDeparture / SECONDS_IN_DAY);
        }

        return trip.getCalendar().isServiceAvailable(serviceDay) ? serviceDay : null;
    }

    // the first time a trip update without a start date gives for a stop, in seconds since the epoch, which tells the
    // day it is of better than the time of the feed, as an update may come many hours ahead; empty for an update with
    // a start date, which tells the day itself
    private static OptionalLong getFirstTime(GtfsRealtime.TripUpdate tripUpdate) {
        if (tripUpdate.getTrip().hasStartDate()) {
            return OptionalLong.empty();
        }
        for (GtfsRealtime.TripUpdate.StopTimeUpdate stopTimeUpdate : tripUpdate.getStopTimeUpdateList()) {
            if (stopTimeUpdate.getArrival().hasTime()) {
                return OptionalLong.of(stopTimeUpdate.getArrival().getTime());
            }
            if (stopTimeUpdate.getDeparture().hasTime()) {
                return OptionalLong.of(stopTimeUpdate.getDeparture().getTime());
            }
        }
        return OptionalLong.empty();
    }

    // whether the first time of a trip update without a start date is days from the time of the feed, so that it tells
    // no service day, such as the time 0 or one in milliseconds
    private static boolean isFirstTimeOfAnotherDay(OptionalLong firstTime, Instant timestamp) {
        if (firstTime.isEmpty()) {
            return false;
        }
        // a time far before the epoch overflows to one far after it
        long distance = firstTime.getAsLong() - timestamp.getEpochSecond();
        return distance < -MAXIMUM_FIRST_TIME_DISTANCE || distance > MAXIMUM_FIRST_TIME_DISTANCE;
    }

    // the service day around the instant on which the trip runs closest to it
    private static @Nullable LocalDate getNearestServiceDay(Trip trip, Instant instant) {
        ZoneId zoneId = trip.getRoute().getAgency().timezone();
        List<? extends StopTime> stopTimes = trip.getStopTimes();
        LocalDate date = instant.atZone(zoneId).toLocalDate();
        LocalDate nearest = null;
        long nearestDistance = Long.MAX_VALUE;
        for (int days = -1; days <= 1; days++) {
            LocalDate serviceDay = date.plusDays(days);
            if (!trip.getCalendar().isServiceAvailable(serviceDay)) {
                continue;
            }
            Instant start = stopTimes.getFirst().departure().toZonedDateTime(serviceDay, zoneId).toInstant();
            Instant end = stopTimes.getLast().arrival().toZonedDateTime(serviceDay, zoneId).toInstant();
            long distance = Math.max(0,
                    Math.max(Duration.between(instant, start).toSeconds(), Duration.between(end, instant).toSeconds()));
            if (distance < nearestDistance) {
                nearest = serviceDay;
                nearestDistance = distance;
            }
        }
        return nearest;
    }

    /**
     * Reads a feed.
     *
     * @param feed      the feed message, in its protocol buffer format.
     * @param timetable the timetable the feed refers to.
     * @return the realtime update of the timetable.
     * @throws IOException              if the feed cannot be parsed.
     * @throws IllegalArgumentException if the feed is refused, see {@link #parse(InputStream)} and
     *                                  {@link #read(Feed, Timetable)}.
     */
    public RealtimeUpdate read(InputStream feed, Timetable timetable) throws IOException {
        return read(parse(feed), timetable);
    }

    /**
     * Parses a feed and checks its header, without reading its trip updates, so that of two feeds only the newer one
     * needs to be read. A differential feed is refused, as it only updates the feed before. A feed without the time it
     * was created at is refused too, as GTFS Realtime requires the time: an update is taken only if it is newer than
     * the one before, so one without its time could neither be told apart from an older one nor be followed by the
     * next. So is a feed whose time is out of range, before 1970 or after the year 9999, as one in milliseconds, which
     * no later feed could follow.
     *
     * @param feed the feed message, in its protocol buffer format.
     * @return the feed, to be read for a timetable.
     * @throws IOException              if the feed cannot be parsed.
     * @throws IllegalArgumentException if the feed is differential, or does not tell the time it was created at, or one
     *                                  out of range.
     */
    public Feed parse(InputStream feed) throws IOException {
        return check(GtfsRealtime.FeedMessage.parseFrom(feed));
    }

    /**
     * Reads a feed for a timetable. A feed that names another version of the schedule than the timetable is refused, as
     * the ids of the trips it names may be those of other trips in the timetable; a feed or a timetable without a
     * version is read.
     *
     * @param feed      the feed, as parsed and checked.
     * @param timetable the timetable the feed refers to.
     * @return the realtime update of the timetable.
     * @throws IllegalArgumentException if the feed refers to another version of the schedule than the timetable.
     */
    public RealtimeUpdate read(Feed feed, Timetable timetable) {
        GtfsRealtime.FeedHeader header = feed.message.getHeader();
        Optional<String> scheduleVersion = timetable.getVersion();
        boolean otherVersion = scheduleVersion.isPresent() && !scheduleVersion.get().equals(header.getFeedVersion());
        if (header.hasFeedVersion() && otherVersion) {
            throw new IllegalArgumentException(String.format(
                    "The feed refers to version '%s' of the GTFS schedule, but the timetable is version '%s'.",
                    header.getFeedVersion(), scheduleVersion.get()));
        }

        Reading reading = new Reading(timetable, feed.timestamp);
        for (GtfsRealtime.FeedEntity entity : feed.message.getEntityList()) {
            if (entity.hasTripUpdate() && !entity.getIsDeleted()) {
                reading.read(entity.getTripUpdate());
            }
        }

        reading.log(header);
        return new RealtimeUpdate(feed.timestamp, reading.getTripUpdates());
    }

    /**
     * Reads a feed message, see {@link #parse(InputStream)} and {@link #read(Feed, Timetable)}.
     */
    RealtimeUpdate read(GtfsRealtime.FeedMessage feed, Timetable timetable) {
        return read(check(feed), timetable);
    }

    // checks the header of a feed, see parse
    private Feed check(GtfsRealtime.FeedMessage feed) {
        GtfsRealtime.FeedHeader header = feed.getHeader();
        if (header.getIncrementality() != GtfsRealtime.FeedHeader.Incrementality.FULL_DATASET) {
            throw new IllegalArgumentException("Feed is differential, only full datasets are supported.");
        }
        if (!header.hasTimestamp()) {
            throw new IllegalArgumentException("The feed does not tell the time it was created at in its header.");
        }
        // the time is unsigned, so one past the long range is negative; one past the year 9999 is likely in
        // milliseconds, and would make the newest feed one that no later feed could follow
        long time = header.getTimestamp();
        if (time < 0 || time > MAXIMUM_TIMESTAMP) {
            throw new IllegalArgumentException("The time the feed was created at is out of range: " + time + ".");
        }
        return new Feed(feed, Instant.ofEpochSecond(time));
    }

    /**
     * What becomes of a trip update.
     */
    private enum Outcome {
        UPDATED,
        CANCELED,
        DELETED,
        // the update neither gives a time nor skips a stop
        WITHOUT_TIMES,
        UNKNOWN_TRIP,
        NOT_RUNNING,
        // the trip is added, duplicated or replaced, or run by frequency
        UNSUPPORTED,
        // a time is of another day, such as with a start date a day late or early, see ExpectedStopTimes, or, without
        // a start date, the first time is days from the time of the feed
        INVALID,
        // another update of the trip on the service day, which the later one replaces
        REPLACED
    }

    /**
     * A feed whose header was checked, see {@link #parse(InputStream)}, which tells the time it was created at before
     * its trip updates are read.
     */
    public static final class Feed {

        private final GtfsRealtime.FeedMessage message;
        private final Instant timestamp;

        private Feed(GtfsRealtime.FeedMessage message, Instant timestamp) {
            this.message = message;
            this.timestamp = timestamp;
        }

        /**
         * The time the feed was created at.
         */
        public Instant getTimestamp() {
            return timestamp;
        }
    }

    /**
     * The trip updates of a feed, as they are read.
     */
    private static final class Reading {

        private final Timetable timetable;
        private final Instant timestamp;
        private final Map<TripOnServiceDay, Update> updates = new HashMap<>();
        private final Map<Outcome, Integer> outcomes = new EnumMap<>(Outcome.class);
        private int unmatched;
        private int movedLater;
        private int movedToStart;

        private Reading(Timetable timetable, Instant timestamp) {
            this.timetable = timetable;
            this.timestamp = timestamp;
        }

        private static Outcome getOutcome(TripUpdate update) {
            if (update.deleted()) {
                return Outcome.DELETED;
            }
            return update.canceled() ? Outcome.CANCELED : Outcome.UPDATED;
        }

        private void read(GtfsRealtime.TripUpdate tripUpdate) {
            GtfsRealtime.TripDescriptor descriptor = tripUpdate.getTrip();
            Trip trip = descriptor.hasTripId() ? timetable.getTrips().get(descriptor.getTripId()) : null;
            if (trip == null || trip.getStopTimes().isEmpty()) {
                count(Outcome.UNKNOWN_TRIP);
                return;
            }

            ScheduleRelationship relationship = descriptor.getScheduleRelationship();
            boolean canceled = CANCELLATIONS.contains(relationship);
            if (!canceled && relationship != ScheduleRelationship.SCHEDULED) {
                count(Outcome.UNSUPPORTED);
                return;
            }

            OptionalLong firstTime = getFirstTime(tripUpdate);
            if (isFirstTimeOfAnotherDay(firstTime, timestamp)) {
                count(Outcome.INVALID);
                return;
            }
            LocalDate serviceDay = getServiceDay(tripUpdate, trip, firstTime, timestamp);
            if (serviceDay == null) {
                count(Outcome.NOT_RUNNING);
                return;
            }

            TripUpdate update;
            if (relationship == ScheduleRelationship.DELETED) {
                update = TripUpdate.deleted(trip.getId(), serviceDay);
            } else if (canceled) {
                update = TripUpdate.canceled(trip.getId(), serviceDay);
            } else {
                ExpectedStopTimes expectedStopTimes = new ExpectedStopTimes(trip, serviceDay, timetable.getStops());
                Integer tripDelay = tripUpdate.hasDelay() ? tripUpdate.getDelay() : null;
                List<StopTimeUpdate> stopTimeUpdates = expectedStopTimes.apply(tripDelay,
                        tripUpdate.getStopTimeUpdateList());
                unmatched += expectedStopTimes.getUnmatched();
                if (stopTimeUpdates == null) {
                    count(expectedStopTimes.isInvalid() ? Outcome.INVALID : Outcome.WITHOUT_TIMES);
                    return;
                }
                if (expectedStopTimes.isMovedLater()) {
                    movedLater++;
                }
                if (expectedStopTimes.isMovedToStart()) {
                    movedToStart++;
                }
                update = new TripUpdate(trip.getId(), serviceDay, false, stopTimeUpdates);
            }

            put(new Update(update, tripUpdate.getTimestamp()));
        }

        // keeps the later of two updates of a trip on a service day, or the last read if neither is later
        private void put(Update update) {
            TripOnServiceDay key = new TripOnServiceDay(update.update().tripId(), update.update().serviceDay());
            Update before = updates.get(key);
            if (before != null) {
                count(Outcome.REPLACED);
                if (before.timestamp() > update.timestamp()) {
                    return;
                }
            }
            updates.put(key, update);
        }

        private void count(Outcome outcome) {
            outcomes.merge(outcome, 1, Integer::sum);
        }

        private List<TripUpdate> getTripUpdates() {
            return updates.values().stream().map(Update::update).toList();
        }

        private void log(GtfsRealtime.FeedHeader header) {
            for (Update update : updates.values()) {
                count(getOutcome(update.update()));
            }
            int total = outcomes.values().stream().mapToInt(Integer::intValue).sum();
            String message = """
                    Read {} trip updates of the feed of {} (version '{}'): {}, {} stop time updates of no stop of \
                    their trip, {} trips with updates running backward moved later, {} with times shortly before \
                    the start of their service day moved to it""";
            log.info(message, total, timestamp, header.getFeedVersion(), outcomes, unmatched, movedLater, movedToStart);

            int invalid = outcomes.getOrDefault(Outcome.INVALID, 0);
            if (invalid > 0) {
                String warning = """
                        {} trip updates give times of another day than their service day and are left out; their \
                        start date or times may be wrong""";
                log.warn(warning, invalid);
            }

            int unknown = outcomes.getOrDefault(Outcome.UNKNOWN_TRIP, 0);
            if (unknown > total / 2) {
                String warning = """
                        {} of {} trip updates name trips the timetable does not have; the feed likely refers to \
                        another version of the GTFS schedule""";
                log.warn(warning, unknown, total);
            }
        }

    }

    /**
     * A trip update and when the feed reported it, or 0 if it does not tell.
     */
    private record Update(TripUpdate update, long timestamp) {
    }

    private record TripOnServiceDay(String tripId, LocalDate serviceDay) {
    }

}
