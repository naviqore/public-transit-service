package org.naviqore.service;

import java.io.IOException;

/**
 * Public transit service with methods for retrieving stops, trips, routes, and connections.
 * <p>
 * A service answers with its schedule alone, or with a realtime update of it: then a trip the update names runs at the
 * times it expects or is canceled. The service gives the scheduled times, and the expected times beside them, see
 * {@link StopTime}, {@link Trip} and {@link Connection}; a query may also be answered as scheduled, see
 * {@link RealtimeMode}. The service does not update itself; its user builds the updated service, see
 * {@link #withRealtime()}.
 */
public interface PublicTransitService extends ScheduleInformationService, ConnectionRoutingService {

    /**
     * Builds the service anew with the current realtime update of its schedule, from the realtime repository of its
     * configuration. The service itself stays as it is, so that it answers until the updated service replaces it. The
     * update replaces any update before, if it is newer: building anew costs time and memory, so an update that is not
     * newer leaves the service as it is.
     *
     * @return the service with the realtime update, or this service if the update is not newer.
     * @throws IllegalStateException         if the service is configured without a realtime repository.
     * @throws UnsupportedOperationException by default, for a service without realtime updates.
     */
    default PublicTransitService withRealtime() throws IOException, InterruptedException {
        throw new UnsupportedOperationException("The service does not support realtime updates.");
    }

}
