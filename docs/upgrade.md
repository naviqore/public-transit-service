# Upgrading from 5.x to 6.0

Version 6.0 adds GTFS Realtime trip updates and makes the travel modes data of the timetable. The service routes with
the expected times of a realtime feed and answers with them beside the planned times; without a realtime feed, which is
the default, it answers as 5.x, except for the travel modes, linked trips over midnight and walks when the clocks
change, see Routing below, and the order of the stop times of a trip at the same time, see Application. Instead of a
fixed list, a timetable lists its own travel modes, each with an id, a name in the language of the timetable and a
category, so that it can have travel modes such as an express train beside a regional one, and a client offers those
the schedule has. A GTFS feed has the travel modes of 5.x, with their names as ids, so that `travelModes=BUS` chooses
the buses as before. How the service applies a realtime update and the travel modes is described in
[routing.md](routing.md#realtime) and [routing.md](routing.md#travel-modes).

## Routing

A vehicle continues as the linked trip of the next service day, by an in-seat transfer (`transfer_type` 4), only if that
trip leaves less than 12 hours after the vehicle arrives; 5.x took it up to 24 hours later. GTFS has a linked trip leave
close to the arrival, so the trip of the next day leaving about a day later is another vehicle, also when a realtime
update has the vehicle arrive later than that trip leaves, as when the trip of its own day is canceled. A linked trip of
the next day that leaves 12 hours or more after the arrival is changed to by the next transfer rule, see
[routing.md](routing.md#transfer-rules).

A walk to the first ride or from the last ride of a connection, and the departure or arrival of the connection, is given
on the clock of the agency of the ride at its instant, as the ride is: in 5.x, a walk to a ride that leaves just after
the clocks go forward gave its departure on the clock after the change, a time the clock did not show, and a walk from a
ride that arrives just before they go back gave its arrival on the clock before the change.

Without realtime data, a query does a little more work than in 5.x, as the service looks up for each ride whether it has
realtime data, so it may take a few percent longer, most of all an isoline, which maps tens of thousands of rides.

## Application

Three properties configure the realtime feed; without `naviqore.gtfs.realtime.uri`, the application has no realtime
updates.

| 6.0 property                           | 6.0 variable                           | Default                          |
|----------------------------------------|----------------------------------------|----------------------------------|
| `naviqore.gtfs.realtime.uri`           | `NAVIQORE_GTFS_REALTIME_URI`           | empty, no realtime updates       |
| `naviqore.gtfs.realtime.authorization` | `NAVIQORE_GTFS_REALTIME_AUTHORIZATION` | empty, no `Authorization` header |
| `naviqore.gtfs.realtime.update-cron`   | `NAVIQORE_GTFS_REALTIME_UPDATE_CRON`   | `0 * * * * *`, every minute      |

The static feed is read as in 5.x, except that `stop_times.txt` must have the `stop_sequence` column, as GTFS requires,
with values that are not negative: a feed without it is refused. The stop times of a trip that leave at the same time
are in the order of their `stop_sequence`, not of the file, if it is below 65 535. A download of the feed from a URL has
to connect and receive the response headers within a minute and be done within half an hour, so that a connection that
stalls does not hold up the next updates; the update then fails, and the service answers with the schedule before. The
realtime updates go on while the static feed is downloaded and read.

## REST API

Breaking: a route gives its travel mode as an object, whose `id` is the string of 5.x, and `GET /schedule` lists the
travel modes instead of telling whether there are any.

| Request or answer               | 5.x                       | 6.0                                                          |
|---------------------------------|---------------------------|--------------------------------------------------------------|
| `travelMode` of a route         | a string, such as `"BUS"` | an object, `{"id": "BUS", "name": "Bus", "category": "BUS"}` |
| `travelModes` of `/routing/...` | values of a fixed list    | ids of `travelModes` of `GET /schedule`                      |
| `GET /schedule`                 | `hasTravelModes`          | `travelModes`, of the routes with trips                      |

A request with a travel mode that is not one of the schedule is refused with 400 `invalid-parameters`, which names the
travel modes of the schedule; 5.x refused a value not in its list with `type-mismatch`. A service that does not support
travel modes (`supportsTravelModes` of `GET /routing`) refuses any with `unsupported-routing-feature`, also all of them,
which 5.x took as none. The category is one of `BUS`, `TRAM`, `RAIL`, `SHIP`, `SUBWAY`, `AERIAL_LIFT`, `FUNICULAR`,
`COACH`, `AIR` and `OTHER`; a client that showed the travel mode of 5.x shows the category, or the name.

Otherwise, an answer without realtime data has the fields of 5.x with the same values, except for linked trips over
midnight and walks when the clocks change (see Routing) and the stop times of a trip at the same time (see
Application), and the fields 6.0 adds: a trip has `realtime` and `canceled`, a stop time `skipped`, all false, the
expected times are absent, and `GET /schedule` has `scheduleLoadedAt` and, if the static feed has a version,
`scheduleVersion`.

- Stop times, legs, connections and the stops of isolines have `expectedDepartureTime` and `expectedArrivalTime` where
  their trip has realtime data on the stop; a trip tells whether it has an update and whether it is canceled, and a stop
  time whether its trip skips the stop.
- Connections, isolines and the stop times of a stop take `realtimeMode`: `REALTIME`, the default, or `SCHEDULED`, which
  leaves the realtime data out for the query. A service with a realtime feed applies it without the parameter.
- `GET /schedule` gives `scheduleVersion`, `scheduleLoadedAt` and, if the service answers with a realtime update,
  `realtimeUpdatedAt`.

## Libraries

The interfaces of the service and the timetable have methods without a default, which an implementation of its own
implements, and the constructors and methods they replace are removed.

| 5.x                                                                       | 6.0                                                                           |
|---------------------------------------------------------------------------|-------------------------------------------------------------------------------|
| `org.naviqore.timetable.type.TravelMode`, an enum                         | a record of `id`, `name` and `category`, a `TravelModeCategory`               |
| –                                                                         | `Timetable.getTravelModes()`, `getVersion()`                                  |
| –                                                                         | `StopTime.stopSequence()` of the timetable                                    |
| `org.naviqore.service.TravelMode`, an enum                                | a record of `id`, `name` and `category`, a `TravelModeCategory`               |
| `ScheduleInformationService.hasTravelModes()`                             | removed, see `getTravelModes()`                                               |
| –                                                                         | `ScheduleInformationService.getScheduleVersion()`, `getScheduleLoadedAt()`    |
| –                                                                         | `ScheduleInformationService.getRealtimeUpdatedAt()`                           |
| `ScheduleInformationService.getStopTimes(..., stopScope)`                 | `getStopTimes(..., stopScope, realtimeMode)`                                  |
| –                                                                         | `PublicTransitService.withRealtime()`                                         |
| –                                                                         | the expected times of `StopTime`, `Connection`, `Walk`, `Transfer`            |
| –                                                                         | `StopTime.isSkipped()`, `Trip.isRealtime()`, `Trip.isCanceled()`              |
| `ConnectionQueryConfig.travelModes`, an `EnumSet`                         | a `Set` of ids, empty for all; and `realtimeMode`                             |
| `ServiceConfig(timetableRepository, ...)`                                 | `ServiceConfig(timetableRepository, realtimeRepository, ...)`, or its builder |
| `RaptorServiceInitializer`, built from its fields                         | `RaptorServiceInitializer(ServiceConfig)`                                     |
| `RoutingQueryFacade(config, schedule, stopIndex, walkCalculator, raptor)` | with `realtimeTrips` and `travelModeIndex`                                    |
| `TimetableTripMaskProvider(timetable, cacheSize, strategy)`               | `TimetableTripMaskProvider(timetable, travelModeIndex, cacheSize, strategy)`  |
| `TypeMapper.map(ConnectionQueryConfig)`                                   | `TypeMapper.map(ConnectionQueryConfig, TravelModeIndex)`                      |
| `org.naviqore.raptor.TravelMode`                                          | removed; the router numbers the travel modes                                  |
| `QueryConfig.travelModes`, an `EnumSet`                                   | a bit mask, a `long`, `ALL_TRAVEL_MODES` for all; and `realtime`              |
| `QueryConfig.needsTravelModeFiltering()`                                  | `QueryConfig.allowsTravelMode(int)`                                           |
| `StopTime` of `naviqore-gtfs`, a record without the stop sequence         | a record with `packedStopSequence`                                            |

- `org.naviqore.timetable.realtime` holds a realtime update of a timetable (`RealtimeUpdate`, `TripUpdate`,
  `StopTimeUpdate`), which `GtfsRealtimeReader` of `naviqore-gtfs` reads from a feed.
- The service takes a `RealtimeRepository` in its `ServiceConfig` and builds itself anew with the current update by
  `PublicTransitService.withRealtime()`, which a service without realtime updates refuses with an
  `UnsupportedOperationException`. `ScheduleInformationService` gives the version of the schedule, when it was loaded
  and when the realtime feed created the update the service answers with.
- An implementation of `Timetable` gives its version, or none, and the stop sequence of each stop time, or none, and
  its travel modes in the order to list them in, with ids of its own, which are unique, and among them the travel mode
  of each route; the service refuses a timetable whose routes with trips have more than 64. `GtfsTravelModes` of
  `naviqore-gtfs` holds the travel modes of GTFS.
- A query of the service with a travel mode that is not one of `ScheduleInformationService.getTravelModes()` fails with
  a `ConnectionRoutingException`. `TravelModeIndex` of the service numbers the travel modes for the router: the number
  of the travel mode of a trip is what `RealtimeLayer.Builder.addTrip` takes.
- The record `StopTime` of `naviqore-gtfs` keeps the stop sequence up to 65 534 in a component of its own,
  `packedStopSequence`: a record pattern of 5.x does not compile, and two stop times that differ in it only are not
  equal; `GtfsScheduleBuilder.addStopTime` without a stop sequence adds a stop time with none, `NO_STOP_SEQUENCE`.

# Upgrading from 4.x to 5.0

Version 5.0 builds the service on a format-neutral timetable, reworks the router around the queries of the RAPTOR
paper (#675), and applies the transfers of particular routes and trips and the pickup and drop-off types of a feed
(#677). This guide lists what operators of the application, clients of its REST API and users of the libraries change
or notice when they upgrade from 4.x. How the router and the service answer is described in [routing.md](routing.md).

## Application

### Properties

The properties moved under `naviqore`, in kebab case, and are grouped by the component that applies them: `gtfs` by
the application, which reads the feed, `service` by the public transit service, `raptor` by its router, `routing` by
the application to the requests of its REST API, and `home-page` by the application. Each property is set by the
environment variable of its name in upper case, with `.` and `-` replaced by `_`, as Spring binds it:
`naviqore.gtfs.static.uri` by `NAVIQORE_GTFS_STATIC_URI`. So every environment variable of the application is renamed,
without a fallback to its 4.x name, which no longer has an effect. The variables of Spring's own properties keep their
names, such as `LOGGING_LEVEL_ROOT`, `MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE` and `SPRINGDOC_API_DOCS_ENABLED`. A
deployment that sets the properties themselves, in an `application.properties` of its own or as `-D` options, sets
them under their new names.

| 4.x property                              | 4.x variable                              | 5.0 property                                               | 5.0 variable                                               |
|-------------------------------------------|-------------------------------------------|------------------------------------------------------------|------------------------------------------------------------|
| `gtfs.static.uri`                         | `GTFS_STATIC_URI`                         | `naviqore.gtfs.static.uri`                                 | `NAVIQORE_GTFS_STATIC_URI`                                 |
| `gtfs.static.update.cron`                 | `GTFS_STATIC_UPDATE_CRON`                 | `naviqore.gtfs.static.update-cron`                         | `NAVIQORE_GTFS_STATIC_UPDATE_CRON`                         |
| `transfer.duration.between.stops.minimum` | `TRANSFER_DURATION_BETWEEN_STOPS_MINIMUM` | `naviqore.service.transfer.duration.between-stops-minimum` | `NAVIQORE_SERVICE_TRANSFER_DURATION_BETWEEN_STOPS_MINIMUM` |
| `transfer.duration.access.egress`         | `TRANSFER_DURATION_ACCESS_EGRESS`         | `naviqore.service.transfer.duration.access-egress`         | `NAVIQORE_SERVICE_TRANSFER_DURATION_ACCESS_EGRESS`         |
| `walk.search.radius`                      | `WALK_SEARCH_RADIUS`                      | `naviqore.service.walk.search-radius`                      | `NAVIQORE_SERVICE_WALK_SEARCH_RADIUS`                      |
| `walk.calculator.type`                    | `WALK_CALCULATOR_TYPE`                    | `naviqore.service.walk.calculator-type`                    | `NAVIQORE_SERVICE_WALK_CALCULATOR_TYPE`                    |
| `walk.speed`                              | `WALK_SPEED`                              | `naviqore.service.walk.speed`                              | `NAVIQORE_SERVICE_WALK_SPEED`                              |
| `walk.duration.minimum`                   | `WALK_DURATION_MINIMUM`                   | `naviqore.service.walk.duration-minimum`                   | `NAVIQORE_SERVICE_WALK_DURATION_MINIMUM`                   |
| –                                         | –                                         | `naviqore.service.optimize-travel-time`                    | `NAVIQORE_SERVICE_OPTIMIZE_TRAVEL_TIME`                    |
| `raptor.days.to.scan`                     | `RAPTOR_DAYS_TO_SCAN`                     | `naviqore.raptor.days-to-scan`                             | `NAVIQORE_RAPTOR_DAYS_TO_SCAN`                             |
| `raptor.range`                            | `RAPTOR_RANGE`                            | removed                                                    | –                                                          |
| `transfer.duration.same.stop.default`     | `TRANSFER_DURATION_SAME_STOP_DEFAULT`     | `naviqore.raptor.same-stop-transfer-duration-default`      | `NAVIQORE_RAPTOR_SAME_STOP_TRANSFER_DURATION_DEFAULT`      |
| `cache.service.day.size`                  | `CACHE_SERVICE_DAY_SIZE`                  | `naviqore.raptor.stop-time-cache-size`                     | `NAVIQORE_RAPTOR_STOP_TIME_CACHE_SIZE`                     |
| `cache.eviction.strategy`                 | `CACHE_EVICTION_STRATEGY`                 | `naviqore.raptor.stop-time-cache-strategy`                 | `NAVIQORE_RAPTOR_STOP_TIME_CACHE_STRATEGY`                 |
| –                                         | –                                         | `naviqore.routing.time-window-duration-maximum`            | `NAVIQORE_ROUTING_TIME_WINDOW_DURATION_MAXIMUM`            |
| `app.home-page.enabled`                   | `APP_HOME_PAGE_ENABLED`                   | `naviqore.home-page.enabled`                               | `NAVIQORE_HOME_PAGE_ENABLED`                               |

### Defaults and resources

- **Travel time.** A connection without a time window leaves as late as its arrival allows: the service queries the
  router a second time for each connection, backward from its arrival, which takes about as long as the first query
  (`naviqore.service.optimize-travel-time`, on by default). `raptor.range` did this in 4.x for a range of its own, and
  was off by default. Turned off, a connection takes the first trip it can catch, as in 4.x by default.
- **Walks between stops.** The application generates walks between the stops within the walk search radius by default,
  as the library of the service always did: `naviqore.service.transfer.duration.between-stops-minimum` is 180 seconds
  instead of -1. So the benchmark, which builds the service with the defaults of the library, measures what the
  application runs. On the Swiss feed, for 300 random pairs of stops on a Tuesday at 08:00, the router has 636 914
  transfers instead of 95 245: the service builds in 6.8–8.0 s instead of 6.3–6.7 s and takes 664 instead of 635 MB of
  heap, a connection query takes 72–74 ms instead of 59–61 ms (+17–25 %), and an isoline takes 236 instead of 252 ms and
  reaches 47 444 instead of 38 349 stops. Of the 232 pairs with a connection, 139 get a better one and none a worse one:
  29 are connected only by the generated walks, and 110 arrive earlier, by 30 minutes in the median. -1 generates no
  walks, as the application did in 4.x.
- **Walk legs.** In the libraries too, a walk from or to a location is a leg of its own if it takes longer than 60
  seconds, instead of 120 (`ServiceConfig.walkDurationMinimum`). The times of a connection include the first and the
  last mile anyway, so the setting only decides whether a walk is a leg. It counts no access or egress time at either
  end, as its property documents: 4.x counted it for the last mile and for the walks from and to a stop without
  departures or arrivals, but not for the first mile.
- **Cache.** 30 service days are cached instead of 5 (`naviqore.raptor.stop-time-cache-size`). A day now holds the
  stop times of the trips running on it only, 26 MB instead of 293 MB on the Swiss feed, so 30 days take less heap
  than 5 did.
- **Router.** `RaptorConfig` has the defaults of the service, in its constants `DEFAULT_*`, to which those of
  `ServiceConfig` for the router refer: 3 days to scan instead of 1 and 30 cached service days instead of 5.
- **Time windows.** A request with a time window longer than a day is refused with status 400 (`invalid-parameters`).
  A query over a time window runs a search for each departure in it and reads the stop times of every day it reaches,
  so a long window takes much time and memory. `naviqore.routing.time-window-duration-maximum` sets the limit in
  seconds; 4.x had none.
- **Startup.** The rows of `transfers.txt` for particular routes and trips are read and applied, 966 934 of them on the
  Swiss feed, which take about 160 MB of heap once the service is built. A row that cannot be applied, invalid or
  naming a stop a trip does not call at, is skipped with a warning instead of failing the reading of the feed, and the
  reader logs how many records of each file it skipped. A station is a stop of `location_type` 1, so a platform with
  boarding areas stays a stop. The reader now reads `location_type`, `pickup_type` and `drop_off_type`, which 4.x
  left out: a value that does not follow the format GTFS specifies, such as a code written as `1.0` by an export that
  turned the column into decimals, fails the reading of the feed and names the file, the record and the field.

### Home page

The home page at `/` shows the version of the service, its health status and the validity of the loaded schedule,
flagged when it does not include today. It links to the API console, the OpenAPI document and the health and metrics
endpoints only where these are enabled, at their configured paths. It no longer shows the operating system, the Java
version or the build time. The build information, which `/actuator/info` shows, has no build time either: Maven fixes
it at 1980-02-01 for reproducible builds.

## REST API

The endpoints and their parameters are those of 4.x. A connection also has its `departureTime` and `arrivalTime`, as
the connection of an isoline already had. A field of an answer that stands for an option of a query is named after its
parameter, so that each option has one name, and the description of the route type is named as in the service:

| Answer                          | 4.x                        | 5.0                            |
|---------------------------------|----------------------------|--------------------------------|
| `GET /routing`                  | `supportsAccessibility`    | `supportsWheelchairAccessible` |
| `GET /routing`                  | `supportsBikes`            | `supportsBikeAllowed`          |
| `GET /schedule`                 | `hasAccessibility`         | `hasWheelchairAccessible`      |
| `GET /schedule`                 | `hasBikes`                 | `hasBikeAllowed`               |
| Trip of a leg or of a stop time | `bikesAllowed`             | `bikeAllowed`                  |
| Route of a trip                 | `transportMode`            | `travelMode`                   |
| Route of a trip                 | `transportModeDescription` | `routeTypeDescription`         |

The detail of an `unsupported-routing-feature` error names the parameter that is not supported. The answers change:

- **Travel time.** Connections without a time window leave as late as their arrival allows, see above.
- **Times at a location.** A connection from or to a location leaves at the time one sets out from it and arrives at
  the time one reaches it: its `departureTime` and `arrivalTime` include the walk and the access time, also where the
  walk is too short to be a leg of its own. A time window and the maximum travel duration apply to these times. A walk
  leg at either end takes the access or egress time at its stop and meets its ride; in 4.x, the first mile from a
  location left it out of its duration and ended before the ride left.
- **Time windows.** A connection query over a time window reports the connections leaving in it that no other
  connection beats, not even one leaving after the window. A window shorter than the headway can therefore be empty. An
  isoline over a time window reports for each stop the shortest travel time among the connections leaving in the
  window. See [time windows](routing.md#connections-over-a-time-window). A window longer than a day is refused, see
  above.
- **Transfers.** The rows of `transfers.txt` for particular routes or trips apply to their trips, of every type: a
  minimum time of their own, a transfer refused, or staying on board while the vehicle continues as another trip, which
  is a ride of its own. A trip is boarded only where it picks up passengers and left only where it sets them down.
  Staying on board needs neither, and a connection shows it as the next ride without a walk, also where the vehicle
  continues from another stop.
- **Maximum travel duration.** A connection query without a time window is searched on for two hours after its time
  (before it, for an arrival query) if a connection takes too long, and reports a connection within the limit that
  leaves in those two hours, or one that beats it; in 4.x the one that takes too long hid it, and the query could find
  no connection. An isoline without a time window still keeps the earliest arrival at a stop only if it is within the
  limit. To learn whether a stop is reached within the limit by any connection of a period, use an isoline with that
  period as its time window, see [the service](routing.md#the-service).
- **Minimum transfer duration.** Where it is longer than the same stop transfer time of a stop, a trip is still boarded
  right after a walk to the stop; in 4.x an earlier arrival on a trip there hid the walk.
- **Walks** between stops take the time the feed gives for their direction, also when the router searches backward.
- **Offset of `dateTime`.** Where the routes share one time zone, as those of a GTFS feed do, an accepted request for
  connections or isolines gives the same answer for the same instant in whatever offset `dateTime` writes it, its times
  read as instants: the days scanned are around the date the instant falls on in that zone, and a time window reaches
  the dates it reaches there. A walk with no ride before or after it is written in the offset of `dateTime`, and with
  routes in several time zones, the dates are those in that offset. In 4.x, an arrival query written in UTC shortly
  after local midnight found the trips of the evening before, and one late on the day before daylight saving time starts
  missed the first trips of the next service day, which run before midnight. `dateTime`, like `from` of the stop times
  of a stop, lies within the validity of the schedule if the date it falls on in the time zone of the routes does, or
  with routes in several time zones the date in its offset. In 4.x, the date in its offset decided: written in UTC, a
  time shortly after local midnight was refused on the first day of the validity and accepted on the day after the last,
  and written in `+03:00`, a time late on the last day was refused. The error of a time outside the validity shows its
  offset.
- **Stop times** of a stop (`/schedule/stops/{stopId}/times`) are dated by the service day they run on, and the same
  window gives the same stop times in whatever offset `from` and `to` are written. In 4.x, they were all dated by the
  date of `from` in its offset, so those of another service day came a day early or late and out of order, as the stop
  times of the day before written past 24:00 in a window after midnight. A window written in UTC that ends shortly after
  local midnight missed the stop times of the next service day, as did one late on the day before daylight saving time
  starts.
- **Ties.** Of equally good connections, the same one is reported on every start of the service.
- **Nearest stops** come nearest first, so that `limit` takes the nearest stops, not any within the radius. A
  `maxDistance` below 1 is refused with 400, where 0 failed with 500.

## Libraries

### Dependencies

`naviqore-public-transit-service` depends on `naviqore-timetable` instead of `naviqore-gtfs`. To build the service
from a GTFS feed, add `naviqore-gtfs`: its `GtfsSchedule` is a `Timetable`. Any other source of a schedule can implement
the interfaces of `naviqore-timetable` instead.

### Service

| 4.x                                                                                            | 5.0                                                                                                         |
|------------------------------------------------------------------------------------------------|-------------------------------------------------------------------------------------------------------------|
| `ServiceConfig.builder().gtfsScheduleRepository(...)`                                          | `ServiceConfig.builder().timetableRepository(...)`                                                          |
| `org.naviqore.service.repo.GtfsScheduleRepository`                                             | `org.naviqore.service.repo.TimetableRepository`                                                             |
| `ServiceConfig.gtfsStaticUpdateCron`, `DEFAULT_GTFS_STATIC_UPDATE_CRON`                        | removed; the application updates its feed (`naviqore.gtfs.static.update-cron`)                              |
| `ServiceConfig.transferDurationSameStopDefault`, `DEFAULT_TRANSFER_DURATION_SAME_STOP_DEFAULT` | `ServiceConfig.raptorSameStopTransferDurationDefault`, `DEFAULT_RAPTOR_SAME_STOP_TRANSFER_DURATION_DEFAULT` |
| `ServiceConfig.raptorRange`, `DEFAULT_RAPTOR_RANGE`                                            | removed; a query with a time window is a range query                                                        |
| –                                                                                              | `ServiceConfig.optimizeTravelTime`, `DEFAULT_OPTIMIZE_TRAVEL_TIME`, `true`                                  |
| `ServiceConfig.cacheServiceDaySize`, `DEFAULT_CACHE_SIZE`                                      | `ServiceConfig.raptorStopTimeCacheSize`, `DEFAULT_RAPTOR_STOP_TIME_CACHE_SIZE`                              |
| `ServiceConfig.cacheEvictionStrategy`, `DEFAULT_CACHE_EVICTION_STRATEGY`                       | `ServiceConfig.raptorStopTimeCacheStrategy`, `DEFAULT_RAPTOR_STOP_TIME_CACHE_STRATEGY`                      |
| package `org.naviqore.service.gtfs.raptor`                                                     | package `org.naviqore.service.raptor`                                                                       |
| `GtfsRaptorService`, `GtfsRaptorServiceInitializer`, `GtfsRaptor…`                             | `RaptorService`, `RaptorServiceInitializer`, `RaptorService…`                                               |
| `GtfsToRaptorConverter`, `GtfsTripMaskProvider`                                                | `TimetableToRaptorConverter`, `TimetableTripMaskProvider`                                                   |
| `StopSortStrategy.getComparator` of `org.naviqore.gtfs.schedule.model.Stop`                    | of `org.naviqore.timetable.model.Stop`                                                                      |

The settings of `ServiceConfig` are named after the properties of the application without `naviqore` and `service`,
such as `walkSpeed` after `naviqore.service.walk.speed`; those starting with `raptor` configure the router.

A repository of a GTFS feed is `() -> new GtfsScheduleReader().read(path)`, as in the [README](../README.md). The
interfaces of `PublicTransitService` and the query configuration are those of 4.x, but for the names of the
[query options](#query-options). The departure and arrival time of a `Connection` include the first and the last mile,
also where a walk is too short to be a leg, see [times at a location](#rest-api). `Validity.isWithin(OffsetDateTime)`
tells whether a time lies within the validity, by its date in the time zone of the routes where they share one.

### GTFS and timetable

- `GtfsSchedule` and the classes of its model implement the interfaces of `org.naviqore.timetable.model`.
- `AccessibilityInformation`, `BikeInformation`, `ServiceDayTime`, `TimeType` and `TransferType` moved from
  `org.naviqore.gtfs.schedule.type` to `org.naviqore.timetable.type`, joined by `PickupDropOffType` and `TravelMode`.
  `GtfsRoutePartitioner` is `org.naviqore.timetable.RoutePartitioner`.
- A stop time has its pickup and drop-off types (`pickupType()`, `dropOffType()`), and a transfer the routes and trips
  it applies to (`getFromRoute()`, `getToRoute()`, `getFromTrip()`, `getToTrip()`).
- `GtfsSchedule.getStopTimes`, like `Timetable.getStopTimes`, returns each stop time with the service day on which it
  falls into the window (`StopTimeOnServiceDay`), since a window across midnight holds stop times of two service days.
- A GTFS stop has its `LocationType`. `GtfsScheduleBuilder.addTransfer` refuses a transfer it cannot apply when it is
  added, with an `IllegalArgumentException`, which the reader logs before it skips the row. A value that does not
  follow the format of its field, and a file that lacks a column the reader requires, fail the reading with a
  `GtfsFormatException`, in every file.

### Router

| 4.x                                                          | 5.0                                                                                                                      |
|--------------------------------------------------------------|--------------------------------------------------------------------------------------------------------------------------|
| `routeEarliestArrival(sourceStops, targetStops, config)`     | `connectionQuery(sourceStops, targetStops, TimeType.DEPARTURE, config)`                                                  |
| `routeLatestDeparture(departureStops, arrivalStops, config)` | `connectionQuery(arrivalStops, departureStops, TimeType.ARRIVAL, config)`: the source stops are where connections arrive |
| `routeIsolines(sourceStops, timeType, config)`               | `isolineQuery(sourceStops, timeType, config)`                                                                            |
| `QueryConfig.raptorRange`, `RaptorConfig.raptorRangeDefault` | `connectionRangeQuery` and `isolineRangeQuery`, with the time window as a `Duration`                                     |

`RaptorRouterBuilder` takes stop times with boarding and alighting, the transfers refused at a stop or between two
(`refuseTransfers`), the transfers of particular routes or trips (`addTripTransfer`) and the first and the last service
day of the trips (`setServiceDays`): the trips of a route keep their order over each change of time of its zone on these
days, also over one without a rule, as in Morocco.

### Query options

An option of a query has the name of its REST parameter in the router and the service too, with `maximum` and
`minimum` spelled out, and so have the features of the service and the data of its trips and routes that stand for it.
`ConnectionQueryConfig` keeps its names; the timetable and the GTFS model keep the names of the GTFS fields, such as
`getBikesAllowed()`.

| 4.x                                                        | 5.0                                                    |
|------------------------------------------------------------|--------------------------------------------------------|
| `QueryConfig.bikeAccessible`                               | `QueryConfig.bikeAllowed`                              |
| `QueryConfig.allowedTravelModes`                           | `QueryConfig.travelModes`                              |
| `RoutingFeatures.supportsMaxTransfers()`                   | `RoutingFeatures.supportsMaximumTransfers()`           |
| `RoutingFeatures.supportsMaxTravelDuration()`              | `RoutingFeatures.supportsMaximumTravelDuration()`      |
| `RoutingFeatures.supportsMaxWalkDuration()`                | `RoutingFeatures.supportsMaximumWalkDuration()`        |
| `RoutingFeatures.supportsMinTransferDuration()`            | `RoutingFeatures.supportsMinimumTransferDuration()`    |
| `RoutingFeatures.supportsAccessibility()`                  | `RoutingFeatures.supportsWheelchairAccessible()`       |
| `RoutingFeatures.supportsBikes()`                          | `RoutingFeatures.supportsBikeAllowed()`                |
| `ScheduleInformationService.hasAccessibilityInformation()` | `ScheduleInformationService.hasWheelchairAccessible()` |
| `ScheduleInformationService.hasBikeInformation()`          | `ScheduleInformationService.hasBikeAllowed()`          |
| `ScheduleInformationService.hasTravelModeInformation()`    | `ScheduleInformationService.hasTravelModes()`          |
| `Trip.isBikesAllowed()`                                    | `Trip.isBikeAllowed()`                                 |
| `Route.getRouteType()`                                     | `Route.getTravelMode()`                                |
