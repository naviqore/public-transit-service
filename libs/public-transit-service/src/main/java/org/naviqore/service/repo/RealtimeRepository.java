package org.naviqore.service.repo;

import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.realtime.RealtimeUpdate;

import java.io.IOException;

/**
 * RealtimeRepository interface provides a contract for retrieving the realtime update of the timetable the service is
 * built from. Implementations read a realtime feed, in any format that provides a {@link RealtimeUpdate}, against the
 * timetable, whose trips and stop times the feed refers to.
 */
public interface RealtimeRepository {

    /**
     * Retrieves the current realtime update of a timetable.
     *
     * @param timetable the timetable the feed refers to.
     * @return the realtime update, with the updates of the trips of the timetable the feed reports, which may expect a
     * trip as scheduled.
     */
    RealtimeUpdate get(Timetable timetable) throws IOException, InterruptedException;

}
