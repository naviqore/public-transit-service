/**
 * Format-neutral model of the realtime updates of a timetable: the trips that run otherwise than scheduled on a service
 * day, as a realtime feed reports them. A realtime format reads its feed into this model against the timetable it
 * updates, so that the trips and times of an update are those of the timetable.
 */
@NullMarked
package org.naviqore.timetable.realtime;

import org.jspecify.annotations.NullMarked;
