# Changelog

## [5.0.1](https://github.com/naviqore/public-transit-service/compare/v5.0.0...v5.0.1) (2026-12-08)


### Bug Fixes

* **gtfs:** fail on a value that does not follow the GTFS format, naming the file, record and field ([48e1c7f](https://github.com/naviqore/public-transit-service/commit/48e1c7f0e35b6d3e81e2e771166dbac006c84c38))
* **gtfs:** fail on a value that does not follow the GTFS format, naming the file, record and field ([dc60b77](https://github.com/naviqore/public-transit-service/commit/dc60b7700a8be559d1cdc5fe958a052514d0b8cb))
* **gtfs:** reject dates that do not exist, malformed times and missing required columns ([5d59a0f](https://github.com/naviqore/public-transit-service/commit/5d59a0f2777ee39dd61d322e9ed086665483573d))


### Performance Improvements

* **gtfs:** resolve the columns of a file once and read each field by its index ([3572c79](https://github.com/naviqore/public-transit-service/commit/3572c79f8c267ccd1250398aeb2656762d626124))


### Documentation

* ask agents to leave attribution lines out of commits and pull requests ([c75659f](https://github.com/naviqore/public-transit-service/commit/c75659f273a2ded4ac82a6b6645484ea77da5171))
* ask agents to leave attribution lines out of commits and pull requests ([7f2e4bb](https://github.com/naviqore/public-transit-service/commit/7f2e4bbc4f95d40076a6b9cf868dde2c637df63f))

## [5.0.0](https://github.com/naviqore/public-transit-service/compare/v4.2.1...v5.0.0) (2026-12-03)


### ⚠ BREAKING CHANGES

* the properties of the app are under `naviqore`, every environment variable of the app is renamed (e.g. `NAVIQORE_GTFS_STATIC_URI`), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see [docs/upgrade.md](https://github.com/naviqore/public-transit-service/blob/v5.0.0/docs/upgrade.md) ([#685](https://github.com/naviqore/public-transit-service/issues/685))
* **raptor:** `RaptorAlgorithm` has `connectionQuery`, `connectionRangeQuery`, `isolineQuery` and `isolineRangeQuery` instead of `routeEarliestArrival`, `routeLatestDeparture` and `routeIsolines`; the range options of the router, the service and the application are removed ([#675](https://github.com/naviqore/public-transit-service/issues/675))
* **service:** `ServiceConfig` takes a `TimetableRepository` instead of a `GtfsScheduleRepository`, and the service no longer depends on `naviqore-gtfs`. `ServiceDayTime`, the shared enums and the route partitioner moved to `naviqore-timetable`, and `org.naviqore.service.gtfs.raptor` is now `org.naviqore.service.raptor` with renamed classes ([#675](https://github.com/naviqore/public-transit-service/issues/675))
* **service:** `GtfsSchedule.getStopTimes`, like `Timetable.getStopTimes`, returns each stop time with its service day, `StopTimeOnServiceDay`, instead of the stop time alone; `GtfsSchedule` keeps its own stop times as `StopTimeOnServiceDay<StopTime>` ([#701](https://github.com/naviqore/public-transit-service/issues/701))


### Features

* rework the RAPTOR router on a format-neutral timetable ([#675](https://github.com/naviqore/public-transit-service/issues/675))
* **raptor:** route with the queries of the RAPTOR paper ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#667](https://github.com/naviqore/public-transit-service/issues/667)
* **service:** build the service from a format-neutral timetable ([#675](https://github.com/naviqore/public-transit-service/issues/675))
* **service:** optimize the travel time of connections ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#667](https://github.com/naviqore/public-transit-service/issues/667)
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677))
* **gtfs:** read the rows of `transfers.txt` for particular routes or trips ([#677](https://github.com/naviqore/public-transit-service/issues/677))
* **timetable:** pickup and drop-off types, transfers of routes and trips ([#677](https://github.com/naviqore/public-transit-service/issues/677))
* **raptor:** board where trips pick up, and apply transfer rules ([#677](https://github.com/naviqore/public-transit-service/issues/677))
* **service:** route with the boarding rules and every type of transfer ([#677](https://github.com/naviqore/public-transit-service/issues/677))
* **benchmark:** measure a change against a baseline version ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#668](https://github.com/naviqore/public-transit-service/issues/668)
* **benchmark:** compare answers over a time window ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#667](https://github.com/naviqore/public-transit-service/issues/667)


### Bug Fixes

* **raptor:** answer a time the same in whatever offset it is written ([#699](https://github.com/naviqore/public-transit-service/issues/699))
* **service:** date the stop times of a stop by their service day ([#701](https://github.com/naviqore/public-transit-service/issues/701))
* **app:** check a time against the validity by its date in the timetable's time zone ([#701](https://github.com/naviqore/public-transit-service/issues/701))
* **raptor:** keep trips in order over changes of time a zone lists without a rule ([#703](https://github.com/naviqore/public-transit-service/issues/703))
* **raptor:** a connection over a time window leaves in it ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#673](https://github.com/naviqore/public-transit-service/issues/673)
* **raptor:** a search arriving walks each transfer in its own direction ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#670](https://github.com/naviqore/public-transit-service/issues/670)
* **raptor:** collect a route's departures in range on every day it runs ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#622](https://github.com/naviqore/public-transit-service/issues/622)
* **raptor:** hold trips that overtake one another in separate routes ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#622](https://github.com/naviqore/public-transit-service/issues/622)
* **raptor:** keep a route's trip unless a better one can be boarded ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#628](https://github.com/naviqore/public-transit-service/issues/628)
* **raptor:** keep a stop's arrival on a trip apart from the one on foot ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#628](https://github.com/naviqore/public-transit-service/issues/628)
* **raptor:** of target stops reached as early, end on the trip ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#674](https://github.com/naviqore/public-transit-service/issues/674)
* **raptor:** take a route's trip by time over all scanned days ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#663](https://github.com/naviqore/public-transit-service/issues/663)
* **raptor:** take an isoline's best label over all rounds ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#619](https://github.com/naviqore/public-transit-service/issues/619)
* **raptor:** the same timetable gives the same answers on every start ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#669](https://github.com/naviqore/public-transit-service/issues/669)
* **raptor:** fold walks into rides by position on the trip ([#675](https://github.com/naviqore/public-transit-service/issues/675))
* **raptor:** keep the legs of a connection in travel order ([#675](https://github.com/naviqore/public-transit-service/issues/675))
* **service:** match ride legs to their calls by instant and position ([#675](https://github.com/naviqore/public-transit-service/issues/675))
* **service:** route the runs of a windowed isoline without a range ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#619](https://github.com/naviqore/public-transit-service/issues/619)
* **gtfs:** a transfer of `transfers.txt` for one route or trip no longer applies to every trip ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#671](https://github.com/naviqore/public-transit-service/issues/671)
* **gtfs:** read a field a row leaves out as its default ([#677](https://github.com/naviqore/public-transit-service/issues/677))
* **utils:** prune k-d tree searches on geographic coordinates ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#664](https://github.com/naviqore/public-transit-service/issues/664)
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685))
* close the routing findings of the reviews of [#685](https://github.com/naviqore/public-transit-service/issues/685) ([#689](https://github.com/naviqore/public-transit-service/issues/689))


### Performance Improvements

* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678))
* **gtfs:** parse the files of a feed in blocks on several threads ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#665](https://github.com/naviqore/public-transit-service/issues/665)
* **raptor:** keep the stop times of the trips running on a day ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#666](https://github.com/naviqore/public-transit-service/issues/666)
* **service:** cache 30 service days by default ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#666](https://github.com/naviqore/public-transit-service/issues/666)
* **raptor:** keep the marked stops in bit sets ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#667](https://github.com/naviqore/public-transit-service/issues/667)
* **raptor:** no debug logs in the route scan's inner loops ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#667](https://github.com/naviqore/public-transit-service/issues/667)
* **raptor:** build the legs of a connection without `ZonedDateTime` ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#627](https://github.com/naviqore/public-transit-service/issues/627)
* **raptor:** collect the time zones of the routes once ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#627](https://github.com/naviqore/public-transit-service/issues/627)
* **service:** find the start of a trip's service day once per trip ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#627](https://github.com/naviqore/public-transit-service/issues/627)
* **service:** map each trip of an isoline once ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#627](https://github.com/naviqore/public-transit-service/issues/627)
* **service:** sort an isoline's stops by times read once ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#627](https://github.com/naviqore/public-transit-service/issues/627)
* **service:** ask each calendar once per day for the trip masks ([#675](https://github.com/naviqore/public-transit-service/issues/675))


### Documentation

* describe the routing of connections and isolines ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#667](https://github.com/naviqore/public-transit-service/issues/667)


### Code Refactoring

* **app:** bind the properties of the app with `@ConfigurationProperties` ([#675](https://github.com/naviqore/public-transit-service/issues/675)), closes [#265](https://github.com/naviqore/public-transit-service/issues/265)

## [4.2.1](https://github.com/naviqore/public-transit-service/compare/v4.2.0...v4.2.1) (2026-10-05)


### Bug Fixes

* **release:** build releases from the release tag and reject snapshot versions ([aef7ba4](https://github.com/naviqore/public-transit-service/commit/aef7ba497d16f9fe53df5d9876c0bb9f2423ce25))
* **release:** build releases from the release tag and reject snapshot versions ([7c65b05](https://github.com/naviqore/public-transit-service/commit/7c65b0547577484fa812305573520c7a9b002d82))

## [4.2.0](https://github.com/naviqore/public-transit-service/compare/v4.1.1...v4.2.0) (2026-09-21)


### Features

* **app:** introduce random stop endpoint ([b0a33e1](https://github.com/naviqore/public-transit-service/commit/b0a33e12e149d31a1a8c353062ca7c91466f7e40))
* **raptor:** map query time window to raptor search range ([31b6970](https://github.com/naviqore/public-transit-service/commit/31b697095b8fa9e3da625fec25bc5f08c5b39d16)), closes [#489](https://github.com/naviqore/public-transit-service/issues/489)


### Bug Fixes

* **service:** preserve global range and stabilize random stop selection ([760f046](https://github.com/naviqore/public-transit-service/commit/760f04612f3e7f3479745bae89765c9d54dfa0bf)), closes [#489](https://github.com/naviqore/public-transit-service/issues/489)


### Documentation

* **service:** clarify explicit unbounded RAPTOR cutoff ([49dac25](https://github.com/naviqore/public-transit-service/commit/49dac251eaee3b692cf55dff57d01340e3a970dd)), closes [#489](https://github.com/naviqore/public-transit-service/issues/489)

## [4.1.1](https://github.com/naviqore/public-transit-service/compare/v4.1.0...v4.1.1) (2026-03-13)


### Bug Fixes

* **isoline:** exclude pure walk connections from time increment calculation ([#481](https://github.com/naviqore/public-transit-service/issues/481)) ([fcdc696](https://github.com/naviqore/public-transit-service/commit/fcdc696a15cb23843e5b733f48b8ec247c35d619))

## [4.1.0](https://github.com/naviqore/public-transit-service/compare/v4.0.0...v4.1.0) (2026-03-02)


### Features

* **app:** enhance StopConnection DTO and move logic to DTO mapper ([3f9b0e4](https://github.com/naviqore/public-transit-service/commit/3f9b0e451b8c934a5b18aece5d81d9b969fb0a1e))

## [4.0.0](https://github.com/naviqore/public-transit-service/compare/v3.0.0...v4.0.0) (2026-02-27)


### ⚠ BREAKING CHANGES

* **service:** ScheduleInformationService.getStopTimes now requires a StopScope parameter.
* **service:** ScheduleInformationService.getStopTimes now requires a StopScope parameter.

### Features

* **app:** add time window duration parameter on routing controller ([515a463](https://github.com/naviqore/public-transit-service/commit/515a463e9c9753ced374dd1cc29ecd3b686d0d3f)), closes [#441](https://github.com/naviqore/public-transit-service/issues/441)
* **app:** improve home page with modern layout ([784010e](https://github.com/naviqore/public-transit-service/commit/784010ec6f0e892c3fbb7afe27b3dbcc4ebe6a65))
* **app:** rename navigation items ([ef49c3f](https://github.com/naviqore/public-transit-service/commit/ef49c3f14eb0400171009dda658937369c016b0b))
* **service:** first running attempt of time window connection routing ([b7f3461](https://github.com/naviqore/public-transit-service/commit/b7f34617724a6ef4464067be5d587ef7f3e92be5)), closes [#441](https://github.com/naviqore/public-transit-service/issues/441)
* **service:** first try with time window routing ([02a4cbb](https://github.com/naviqore/public-transit-service/commit/02a4cbb6b9862e88aaf2f0dcfc816743658a5c96)), closes [#441](https://github.com/naviqore/public-transit-service/issues/441)
* **service:** first try with time window routing on isolines ([77057c3](https://github.com/naviqore/public-transit-service/commit/77057c307383d89d11f26e3e2621d03893c97706))
* **service:** implement stop scope resolution for stop events ([a2ab50c](https://github.com/naviqore/public-transit-service/commit/a2ab50c1e2219afe0f5fe344dd1bdc4fe0f879a0)), closes [#441](https://github.com/naviqore/public-transit-service/issues/441)
* **service:** implement stop scope resolution for stop events ([ba89ff1](https://github.com/naviqore/public-transit-service/commit/ba89ff1ade9f4695cdd61f0ebae1f76fc38b7df4))


### Bug Fixes

* **service:** Do not translate maxTravelDuration from service to raptor as they do not relate well. ([86c082f](https://github.com/naviqore/public-transit-service/commit/86c082fadf1b00578a13c40921f1bf864772e42d))
* **service:** fix isBelowMaximumTravelTime always being true ([a766271](https://github.com/naviqore/public-transit-service/commit/a7662713913b042442ef04a993116571e48ce40a))
* **service:** Minor fix to Isoline implementation removing departure/arrival times outside of timewindow (if timewindow is set) ([653ad39](https://github.com/naviqore/public-transit-service/commit/653ad39f8f287d061b104590aef775c7de8c69bb))
* **service:** remove connections that start after requested time window ([0a6bc9f](https://github.com/naviqore/public-transit-service/commit/0a6bc9fb167dcd7fa7b07b4b76ffe88fb05118b8))
* **service:** Remove duplicated connections from timewindow connection queries. ([bc88599](https://github.com/naviqore/public-transit-service/commit/bc88599b6434dd37a92b6fb027528cac066e53bd))


### Documentation

* **app:** remove todo, keep from and to logic for schedule stop time requests ([bff3ab7](https://github.com/naviqore/public-transit-service/commit/bff3ab7eea3d31525d002bc151a83ab23b14bcdf))

## [3.0.0](https://github.com/naviqore/public-transit-service/compare/v2.3.0...v3.0.0) (2026-02-08)


### ⚠ BREAKING CHANGES

* The REST API changes and will break clients.
* **app:** API endpoints now require and return date-time strings with timezone offsets.
* **service:** Service interfaces now use `OffsetDateTime`. `getNextDepartures` is renamed to `getStopTimes`. `getNearestStops` signature is modified.
* **raptor:** RaptorAlgorithm interface now uses OffsetDateTime instead of LocalDateTime.
* **gtfs:** Public interface of the GtfsSchedule and model classes now require OffsetDateTime instead of LocalDateTime. GtfsSchedule has replaced getNextDepartures with getStopTimes.
* **app:** API Error response schema change.

### Features

* **app:** migrate REST API to OffsetDateTime ([eb80037](https://github.com/naviqore/public-transit-service/commit/eb800373782bd2b4621965b5d014df3cb0a51701)), closes [#422](https://github.com/naviqore/public-transit-service/issues/422)
* **app:** standardize api level errors and separate validation logic in controller ([936befd](https://github.com/naviqore/public-transit-service/commit/936befdb37c91221955f98c292f3e2ddd4be775d)), closes [#174](https://github.com/naviqore/public-transit-service/issues/174)
* **gtfs:** migrate to OffsetDateTime and implement DST-safe stop time requests ([eb46bf6](https://github.com/naviqore/public-transit-service/commit/eb46bf62f3c0d69f5afe71073376c7d179f7f609)), closes [#422](https://github.com/naviqore/public-transit-service/issues/422)
* **gtfs:** update link to timetable 2026 for switzerland ([e74a69c](https://github.com/naviqore/public-transit-service/commit/e74a69c4458b87933aa9d8c490028f0c774ad0d1))
* move validation handling to service package in app ([b32ccd4](https://github.com/naviqore/public-transit-service/commit/b32ccd49b34f7fed06ddf55e8fa1c3b051c4eec5))
* **raptor:** apply UTC offsets in route scanning and post-processing ([2c6ada5](https://github.com/naviqore/public-transit-service/commit/2c6ada5eb9013ba8de89ac2e99de4e5e28836d64)), closes [#422](https://github.com/naviqore/public-transit-service/issues/422)
* **raptor:** migrate RAPTOR router to OffsetDateTime for timezone-awareness ([42e8226](https://github.com/naviqore/public-transit-service/commit/42e8226289baff4969e3dcff1ce25361e2ad4635)), closes [#422](https://github.com/naviqore/public-transit-service/issues/422)
* **raptor:** return local agency timezones instead of UTC ([88480c4](https://github.com/naviqore/public-transit-service/commit/88480c472f9a006efa7fd61de48023d1d3f04e23)), closes [#422](https://github.com/naviqore/public-transit-service/issues/422)
* **service:** migrate to OffsetDateTime and update APIs ([c7af86f](https://github.com/naviqore/public-transit-service/commit/c7af86fbb38be999452cbed64243e65daab82f26)), closes [#422](https://github.com/naviqore/public-transit-service/issues/422)
* **service:** sort connection and isoline query results ([0f5d38a](https://github.com/naviqore/public-transit-service/commit/0f5d38ab195fee9aac8d8354a561aa4ae1506cfb)), closes [#422](https://github.com/naviqore/public-transit-service/issues/422)


### Bug Fixes

* correct distributionUrl in maven-wrapper.properties ([dba9711](https://github.com/naviqore/public-transit-service/commit/dba9711ad1b82dcced5787fa0489a0a313c4e8c1))
* correct distributionUrl in maven-wrapper.properties ([c7ac8f1](https://github.com/naviqore/public-transit-service/commit/c7ac8f1cda9b5e60db90b25a130b68d6b6a7ffbe))
* **docker:** resolve build failure from deprecated base image ([581b8b7](https://github.com/naviqore/public-transit-service/commit/581b8b7199b9e0d59bad055e72c5312a0d975fd4))


### Code Refactoring

* standardize terminology for durations and transfers ([261e208](https://github.com/naviqore/public-transit-service/commit/261e208261000c5b7b7d5b3d7d02eaa273473097)), closes [#422](https://github.com/naviqore/public-transit-service/issues/422)

## [2.3.0](https://github.com/naviqore/public-transit-service/compare/v2.2.0...v2.3.0) (2025-09-02)


### Features

* **service:** relevance-based sorting for stop search ([56ac408](https://github.com/naviqore/public-transit-service/commit/56ac40892c6d77d3a760d63f44da5df95c758226))
* **service:** relevance-based sorting for stop search ([a9126d6](https://github.com/naviqore/public-transit-service/commit/a9126d60dfd206b14670d52e4134bccc543e5505))


### Documentation

* **service:** remove "e.g." in Javadoc comment since all options are listed ([e7c403d](https://github.com/naviqore/public-transit-service/commit/e7c403d9a8f9063fda04485f7cb483b737da4798))

## [2.2.0](https://github.com/naviqore/public-transit-service/compare/v2.1.1...v2.2.0) (2025-08-28)


### Features

* **app:** add support for S3-compatible services ([2ebffeb](https://github.com/naviqore/public-transit-service/commit/2ebffeb70c9c99ada83b6e495d110c1b765f2500))
* **app:** add support for S3-compatible services ([f8caf65](https://github.com/naviqore/public-transit-service/commit/f8caf6562fea44db752edaf91f00ce6fb6986928))
* **gtfs:** support for in-seat transfer types ([8e33a09](https://github.com/naviqore/public-transit-service/commit/8e33a096851fa8558c08b3ef7cd6d7faf4305a69))
* **gtfs:** support for in-seat transfer types ([adc9816](https://github.com/naviqore/public-transit-service/commit/adc98165c20cceb420acda009e72508c8924b520))

## [2.1.1](https://github.com/naviqore/public-transit-service/compare/v2.1.0...v2.1.1) (2025-05-08)


### Bug Fixes

* correct version tag of image ([90fbaf4](https://github.com/naviqore/public-transit-service/commit/90fbaf4224cd33fe8341e6ac34c2e6aff13a423b))
* correct version tag of image ([3a907c8](https://github.com/naviqore/public-transit-service/commit/3a907c8f50640beaaa9b3c69356002859309c85c))

## [2.1.0](https://github.com/naviqore/public-transit-service/compare/v2.0.0...v2.1.0) (2025-05-08)


### Features

* add repository to config directly instead of gtfs uri ([8b57cbb](https://github.com/naviqore/public-transit-service/commit/8b57cbbdd39cccb3045a1fa088916e3a22a22881))
* **app:** add support for loading GTFS feed from S3 URI ([284941b](https://github.com/naviqore/public-transit-service/commit/284941b7d26b3d632d6fd2c68bffefba15404139))
* fully automate release pipeline ([4b012c0](https://github.com/naviqore/public-transit-service/commit/4b012c042b84f7255a6db7c2fe61b587fe9f6037))
* introduce a builder pattern for connection query config ([0bf1a1b](https://github.com/naviqore/public-transit-service/commit/0bf1a1b9452a368c2777660575dd1da7a5c8f9e2))
* introduce a builder pattern for service config ([aa1bba5](https://github.com/naviqore/public-transit-service/commit/aa1bba5755994a9a558620b31f980701dd125774))
* move error handling from library to app layer ([a07e9f0](https://github.com/naviqore/public-transit-service/commit/a07e9f0bb3c068085efd0ac6fbb08686751ef843))


### Bug Fixes

* add spring-boot-starter-validation to resolve Bean Validation provider issue ([eb2f930](https://github.com/naviqore/public-transit-service/commit/eb2f930f63000129b498c60a22f70257c1853866))
* correct folder path org.naviqore.app ([207c6f5](https://github.com/naviqore/public-transit-service/commit/207c6f587f474d8f823a2755851d092a53fe9433))


### Documentation

* add a hint to maven central in README ([57a1b54](https://github.com/naviqore/public-transit-service/commit/57a1b543c0cbb9572cf3abb39b38754cb9c95fe4))
* refer to RAPTOR in upper case ([577abff](https://github.com/naviqore/public-transit-service/commit/577abff53bac8e9fa7ba4483177b01f1cc2c2ddf))
* update public transit service example ([8925ddd](https://github.com/naviqore/public-transit-service/commit/8925dddf630f078a777c6787dbd160d16597bdef))

## [2.0.0](https://github.com/naviqore/public-transit-service/compare/v1.2.0...v2.0.0) (2025-04-27)


### ⚠ BREAKING CHANGES

* **mvn:** The structure of the project has been altered significantly.
* **domain:** groupId and all domain references now use .org

### Features

* **api:** add global CORS configuration for public API access ([807f5a2](https://github.com/naviqore/public-transit-service/commit/807f5a2a14769b0091cb53c40ef831d56c7f583c)), closes [#208](https://github.com/naviqore/public-transit-service/issues/208)
* introduce central data provider for GTFS datasets in the gtfs sample module ([a5212a8](https://github.com/naviqore/public-transit-service/commit/a5212a8fd3098801545e844121e3bd5d56a7bb48)), closes [#208](https://github.com/naviqore/public-transit-service/issues/208)


### Bug Fixes

* change visibility of RAPTOR benchmark to public ([c97d0ef](https://github.com/naviqore/public-transit-service/commit/c97d0ef2312e56dea2dcf26b72b4d977b3631a0e)), closes [#208](https://github.com/naviqore/public-transit-service/issues/208)
* **release:** add issue write permissions to GitHub release please ac… ([ffb427c](https://github.com/naviqore/public-transit-service/commit/ffb427c0fd09f5d4bee2e9516bc3b09724dab28a))
* **release:** add issue write permissions to GitHub release please action ([0c14d58](https://github.com/naviqore/public-transit-service/commit/0c14d5841e0876e92477cfb4f0eaa938ea13f970))
* typo in README ([9edaff7](https://github.com/naviqore/public-transit-service/commit/9edaff753854ef33298ebd3ea0d1706b428602c0)), closes [#208](https://github.com/naviqore/public-transit-service/issues/208)


### Documentation

* rework CONTRIBUTING.md and README.md ([5d92a70](https://github.com/naviqore/public-transit-service/commit/5d92a70e17dc00c391bf1efc98b7b7738221e23d)), closes [#208](https://github.com/naviqore/public-transit-service/issues/208)
* rework README.md ([3619415](https://github.com/naviqore/public-transit-service/commit/36194151aadebeee98297738141ee29f809f2573)), closes [#208](https://github.com/naviqore/public-transit-service/issues/208)
* update README ([190f473](https://github.com/naviqore/public-transit-service/commit/190f4739f9110d62066b3bcb27b30235658c0f47)), closes [#208](https://github.com/naviqore/public-transit-service/issues/208)


### Code Refactoring

* **domain:** migrate from .ch to .org for OSS alignment ([d156dae](https://github.com/naviqore/public-transit-service/commit/d156daeaf84025de329b0ee13bf85a5b0a5d4409)), closes [#208](https://github.com/naviqore/public-transit-service/issues/208)
* **mvn:** split project into maven modules ([998a450](https://github.com/naviqore/public-transit-service/commit/998a45025cfa2442ddf88164337c89cd9f7c8b9d)), closes [#208](https://github.com/naviqore/public-transit-service/issues/208)
