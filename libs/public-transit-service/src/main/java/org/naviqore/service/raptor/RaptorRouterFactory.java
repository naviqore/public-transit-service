package org.naviqore.service.raptor;

import org.jspecify.annotations.Nullable;
import org.naviqore.raptor.router.RaptorConfig;
import org.naviqore.raptor.router.RaptorRouter;
import org.naviqore.service.config.ServiceConfig;
import org.naviqore.service.raptor.convert.RealtimeTrips;
import org.naviqore.service.raptor.convert.TimetableToRaptorConverter;
import org.naviqore.service.raptor.convert.TimetableTripMaskProvider;
import org.naviqore.service.raptor.convert.TransferGenerator;
import org.naviqore.timetable.RoutePartitioner;
import org.naviqore.timetable.model.Stop;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.utils.cache.EvictionCache;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Builds the RAPTOR routers of a timetable: with its scheduled trips alone, or also with the realtime trips of an
 * update. What does not depend on the update is prepared once for all routers: the sub-routes of the timetable and the
 * walks generated between its stops.
 */
class RaptorRouterFactory {

    private final ServiceConfig config;
    private final Timetable schedule;
    private final RoutePartitioner partitioner;
    private final List<TransferGenerator> transferGenerators;

    RaptorRouterFactory(ServiceConfig config, Timetable schedule, List<TransferGenerator> transferGenerators) {
        this.config = config;
        this.schedule = schedule;
        this.partitioner = new RoutePartitioner(schedule);
        this.transferGenerators = transferGenerators.stream().<TransferGenerator>map(GeneratedOnce::new).toList();
    }

    /**
     * Builds a router, with the stop times of the service days around the realtime updates prepared, so that the first
     * queries after it replaces another router do not build them.
     *
     * @param realtimeTrips the realtime trips to run beside the scheduled trips.
     */
    RaptorRouter create(RealtimeTrips realtimeTrips) {
        // setup cache and trip mask provider
        EvictionCache.Strategy cacheStrategy = EvictionCache.Strategy.valueOf(
                config.getRaptorStopTimeCacheStrategy().name());
        TimetableTripMaskProvider tripMaskProvider = new TimetableTripMaskProvider(schedule, realtimeTrips,
                config.getRaptorStopTimeCacheSize(), cacheStrategy);

        // configure raptor
        RaptorConfig raptorConfig = RaptorConfig.builder()
                .daysToScan(config.getRaptorDaysToScan())
                .sameStopTransferDurationDefault(config.getRaptorSameStopTransferDurationDefault())
                .stopTimeCacheSize(config.getRaptorStopTimeCacheSize())
                .stopTimeCacheStrategy(cacheStrategy)
                .maskProvider(tripMaskProvider)
                .build();

        RaptorRouter router = new TimetableToRaptorConverter(raptorConfig, schedule, partitioner, transferGenerators,
                realtimeTrips).run();

        // a query scans the service days around its date, see RaptorConfig#getDaysToScan()
        Set<LocalDate> serviceDays = new TreeSet<>();
        for (LocalDate serviceDay : realtimeTrips.getServiceDays()) {
            serviceDays.add(serviceDay.minusDays(1));
            serviceDays.add(serviceDay);
            serviceDays.add(serviceDay.plusDays(1));
        }
        serviceDays.forEach(router::prepareStopTimesForDate);

        return router;
    }

    /**
     * Generates the walks between the stops once, which are the same for each router of the timetable.
     */
    private static final class GeneratedOnce implements TransferGenerator {

        private final TransferGenerator generator;
        private @Nullable List<Transfer> transfers;

        private GeneratedOnce(TransferGenerator generator) {
            this.generator = generator;
        }

        @Override
        public synchronized List<Transfer> generateTransfers(Collection<Stop> stops) {
            if (transfers == null) {
                transfers = generator.generateTransfers(stops);
            }
            return transfers;
        }
    }

}
