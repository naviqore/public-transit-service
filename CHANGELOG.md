# Changelog

## [5.0.0](https://github.com/naviqore/public-transit-service/compare/v4.2.1...v5.0.0) (2026-12-03)


### ⚠ BREAKING CHANGES

* **service:** GtfsSchedule.getStopTimes, like Timetable.getStopTimes, returns each stop time with its service day, StopTimeOnServiceDay, instead of the stop time alone; GtfsSchedule keeps its own stop times as StopTimeOnServiceDay<StopTime>.
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* rework the RAPTOR router on a format-neutral timetable ([#675](https://github.com/naviqore/public-transit-service/issues/675))
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* the properties of the app are under naviqore, every environment variable of the app is renamed (e.g. NAVIQORE_GTFS_STATIC_URI), REST answers rename the fields of routing and schedule features, of a trip's bike and of a route's travel mode, a time window longer than a day is refused, and the app generates walks between stops by default; see docs/upgrade.md
* **app:** the properties of the service moved under app, in kebab case: e.g. gtfs.static.uri is app.gtfs.static.uri and transfer.duration.same.stop.default is app.transfer.duration.same-stop-default. The environment variables keep their names.
* **raptor:** RaptorAlgorithm has connectionQuery, connectionRangeQuery, isolineQuery and isolineRangeQuery instead of routeEarliestArrival, routeLatestDeparture and routeIsolines; the range options of the router, the service and the application are removed.
* **service:** ServiceConfig takes a TimetableRepository instead of a GtfsScheduleRepository, and the service no longer depends on naviqore-gtfs. ServiceDayTime, the shared enums and the route partitioner moved to naviqore-timetable, and org.naviqore.service.gtfs.raptor is now org.naviqore.service.raptor with renamed classes.

### Features

* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([760cba1](https://github.com/naviqore/public-transit-service/commit/760cba146b5069049f54eeef8dd36c89bd50b944))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([6bb9cf6](https://github.com/naviqore/public-transit-service/commit/6bb9cf615005319f1283c2044b6ddaaa62ac4a5b))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([7928dd6](https://github.com/naviqore/public-transit-service/commit/7928dd605eeaf81ca27f79cd8f8a6d48f668223a))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([67ea238](https://github.com/naviqore/public-transit-service/commit/67ea238061081d95716ef4ed1de412203d3ec9f7))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([ea31050](https://github.com/naviqore/public-transit-service/commit/ea310507a440ee21eedc4291a176afd61bfae017))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([bf8d301](https://github.com/naviqore/public-transit-service/commit/bf8d301c55db293a1869445929ea6e5d34b9d475))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([ebe0b4e](https://github.com/naviqore/public-transit-service/commit/ebe0b4e7465d6cd4f926abc7f014dccee7d42631))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([bb5c633](https://github.com/naviqore/public-transit-service/commit/bb5c6338d38d4e0191b16baeeb20b974fcd02c5f))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([2bede30](https://github.com/naviqore/public-transit-service/commit/2bede303398cd6a295ddaf5f35736e1de0cd92df))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([04456fd](https://github.com/naviqore/public-transit-service/commit/04456fde23a82d5e77e3fa321ba04c70c9c9ddf1))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([8f0e509](https://github.com/naviqore/public-transit-service/commit/8f0e509b7932168d087557b74b627d1ac97500d3))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([eea432d](https://github.com/naviqore/public-transit-service/commit/eea432d833a73674acf8bed096a8f64274ebe605))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([e2dffdd](https://github.com/naviqore/public-transit-service/commit/e2dffdd61db3c6fe2a20f7132506cd6973b5f9dd))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([a239975](https://github.com/naviqore/public-transit-service/commit/a239975b18580518aa3edd9213a33d1595c12c76))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([f83b0f3](https://github.com/naviqore/public-transit-service/commit/f83b0f3d90495e8943503695ef464ff1dac66086))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([4ce0482](https://github.com/naviqore/public-transit-service/commit/4ce048253c47075ac23c205fb7bdee69af571425))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([f44bd61](https://github.com/naviqore/public-transit-service/commit/f44bd6136b569742d8905c57a00ea2d3f7f8be88))
* apply the transfers of particular routes and trips, and pickup and drop-off types ([#677](https://github.com/naviqore/public-transit-service/issues/677)) ([a0efe50](https://github.com/naviqore/public-transit-service/commit/a0efe506380ac1a7394a5346c6144b9be610114c))
* **benchmark:** compare answers over a time window ([4f319e1](https://github.com/naviqore/public-transit-service/commit/4f319e122f929c779d0cf08864575898f7f6584a)), closes [#667](https://github.com/naviqore/public-transit-service/issues/667)
* **benchmark:** measure a change against a baseline version ([c5f914b](https://github.com/naviqore/public-transit-service/commit/c5f914b860b7ee10a657ab00b5d9cf09d009d736)), closes [#668](https://github.com/naviqore/public-transit-service/issues/668)
* **gtfs:** read the rows of transfers.txt for particular routes or trips ([d0635ec](https://github.com/naviqore/public-transit-service/commit/d0635ec885198d9fe69efecfb04824781154ac8a))
* **raptor:** board where trips pick up, and apply transfer rules ([a8a7fca](https://github.com/naviqore/public-transit-service/commit/a8a7fca2195d919c7d029d8c1207b7041ffe726d))
* **raptor:** route with the queries of the RAPTOR paper ([710eeb7](https://github.com/naviqore/public-transit-service/commit/710eeb784cde86660c8c7c6c8a8f77f2c124f6c3)), closes [#667](https://github.com/naviqore/public-transit-service/issues/667)
* rework the RAPTOR router on a format-neutral timetable ([#675](https://github.com/naviqore/public-transit-service/issues/675)) ([5b2337e](https://github.com/naviqore/public-transit-service/commit/5b2337e4299a1e5ae355c56df0581314f71614f6))
* **service:** build the service from a format-neutral timetable ([b681f30](https://github.com/naviqore/public-transit-service/commit/b681f30f9b80ee517730deccebd58a6266590630))
* **service:** optimize the travel time of connections ([81a494c](https://github.com/naviqore/public-transit-service/commit/81a494c21595e284148b62aa9a4c524e970926a7)), closes [#667](https://github.com/naviqore/public-transit-service/issues/667)
* **service:** route with the boarding rules and every type of transfer ([a2e7a5e](https://github.com/naviqore/public-transit-service/commit/a2e7a5e8e35fb2cae060fd530b576d820efa28b5))
* **timetable:** pickup and drop-off types, transfers of routes and trips ([859a3ee](https://github.com/naviqore/public-transit-service/commit/859a3ee83c2c063ad221adf1d43d5376fb960753))


### Bug Fixes

* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([760cba1](https://github.com/naviqore/public-transit-service/commit/760cba146b5069049f54eeef8dd36c89bd50b944))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([6bb9cf6](https://github.com/naviqore/public-transit-service/commit/6bb9cf615005319f1283c2044b6ddaaa62ac4a5b))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([c4e8448](https://github.com/naviqore/public-transit-service/commit/c4e84481e5df22a276e35ae60608c1be1a961d81))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([7928dd6](https://github.com/naviqore/public-transit-service/commit/7928dd605eeaf81ca27f79cd8f8a6d48f668223a))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([67ea238](https://github.com/naviqore/public-transit-service/commit/67ea238061081d95716ef4ed1de412203d3ec9f7))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([ea31050](https://github.com/naviqore/public-transit-service/commit/ea310507a440ee21eedc4291a176afd61bfae017))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([bf8d301](https://github.com/naviqore/public-transit-service/commit/bf8d301c55db293a1869445929ea6e5d34b9d475))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([ebe0b4e](https://github.com/naviqore/public-transit-service/commit/ebe0b4e7465d6cd4f926abc7f014dccee7d42631))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([bb5c633](https://github.com/naviqore/public-transit-service/commit/bb5c6338d38d4e0191b16baeeb20b974fcd02c5f))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([2bede30](https://github.com/naviqore/public-transit-service/commit/2bede303398cd6a295ddaf5f35736e1de0cd92df))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([04456fd](https://github.com/naviqore/public-transit-service/commit/04456fde23a82d5e77e3fa321ba04c70c9c9ddf1))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([8f0e509](https://github.com/naviqore/public-transit-service/commit/8f0e509b7932168d087557b74b627d1ac97500d3))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([eea432d](https://github.com/naviqore/public-transit-service/commit/eea432d833a73674acf8bed096a8f64274ebe605))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([e2dffdd](https://github.com/naviqore/public-transit-service/commit/e2dffdd61db3c6fe2a20f7132506cd6973b5f9dd))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([a239975](https://github.com/naviqore/public-transit-service/commit/a239975b18580518aa3edd9213a33d1595c12c76))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([f83b0f3](https://github.com/naviqore/public-transit-service/commit/f83b0f3d90495e8943503695ef464ff1dac66086))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([4ce0482](https://github.com/naviqore/public-transit-service/commit/4ce048253c47075ac23c205fb7bdee69af571425))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([f44bd61](https://github.com/naviqore/public-transit-service/commit/f44bd6136b569742d8905c57a00ea2d3f7f8be88))
* address the review of 5.0 and make its configuration and API consistent ([#685](https://github.com/naviqore/public-transit-service/issues/685)) ([a0efe50](https://github.com/naviqore/public-transit-service/commit/a0efe506380ac1a7394a5346c6144b9be610114c))
* **app:** check a time against the validity by its date in the timetable's time zone ([14b7157](https://github.com/naviqore/public-transit-service/commit/14b715752803d05892cae3563ae0ea4e43288b70))
* **benchmark:** record the log of each subject in one JVM ([627bf8c](https://github.com/naviqore/public-transit-service/commit/627bf8c957a08f76836ac965e470abc8ae03fed9))
* close the routing findings of the reviews of [#685](https://github.com/naviqore/public-transit-service/issues/685) ([9efd454](https://github.com/naviqore/public-transit-service/commit/9efd454969fe69b1f11dd8d705e72127d975fb4a))
* **gtfs:** leave out the transfers of particular routes or trips ([62e6e35](https://github.com/naviqore/public-transit-service/commit/62e6e35cc0eeededf057119397a39c559efa6e76)), closes [#671](https://github.com/naviqore/public-transit-service/issues/671)
* **gtfs:** read a field a row leaves out as its default ([396f50d](https://github.com/naviqore/public-transit-service/commit/396f50d7bcd16c2d6c426ea3fd4c7006f0bd3683))
* **raptor:** a connection over a time window leaves in it ([85d52e8](https://github.com/naviqore/public-transit-service/commit/85d52e80fae958310e2ef08b08e6243adec6228c)), closes [#673](https://github.com/naviqore/public-transit-service/issues/673)
* **raptor:** a search arriving walks each transfer in its own direction ([39ecef4](https://github.com/naviqore/public-transit-service/commit/39ecef40388162e3a2461caf2903daaa361ec6a8)), closes [#670](https://github.com/naviqore/public-transit-service/issues/670)
* **raptor:** address the review of the query time in any offset ([b9a4b6f](https://github.com/naviqore/public-transit-service/commit/b9a4b6fd985088795ddf5142e772f8ce6c68a9c8))
* **raptor:** answer a time the same in whatever offset it is written ([8774779](https://github.com/naviqore/public-transit-service/commit/8774779ba1852743921247feffedd0a47b6efa34))
* **raptor:** answer a time the same in whatever offset it is written ([34f0600](https://github.com/naviqore/public-transit-service/commit/34f06001182b8c307948aa73db2b694287a52c2e))
* **raptor:** apply the trip transfers of each trip and link trips on their service day ([89ab6dd](https://github.com/naviqore/public-transit-service/commit/89ab6dd23089b331dfae28d5cf96b5739e523163))
* **raptor:** change to a linked trip of another service day by the next rule ([b288888](https://github.com/naviqore/public-transit-service/commit/b288888fad184d56aafbbc885e537ecf9f6ad2a3))
* **raptor:** change to the faster of trips leaving at the same time ([b757b34](https://github.com/naviqore/public-transit-service/commit/b757b344dde542143785b1c4f0b976ab64ded33d))
* **raptor:** collect a route's departures in range on every day it runs ([33bd6d3](https://github.com/naviqore/public-transit-service/commit/33bd6d3cb455668ea4e26a81e063fa063e20e45a)), closes [#622](https://github.com/naviqore/public-transit-service/issues/622)
* **raptor:** compare a walk to a stop by the transfer time the query asks for ([7568874](https://github.com/naviqore/public-transit-service/commit/7568874ece97538fbf1abe091c1e7681d0de9f44))
* **raptor:** cut nothing off with a maximum travel duration beyond the times of the router ([a525dcf](https://github.com/naviqore/public-transit-service/commit/a525dcfbb3138c10c40557d4c349c36a602c348e))
* **raptor:** fold walks into rides by position on the trip ([6652260](https://github.com/naviqore/public-transit-service/commit/665226013068f7b81206470aedb7b0288d44373e))
* **raptor:** follow every trip of a route along its own trip transfer ([506ad0e](https://github.com/naviqore/public-transit-service/commit/506ad0e4662b5d6127a33816a4b9502be293725f))
* **raptor:** give each start of a journey its own window in isoline range queries ([ce91f23](https://github.com/naviqore/public-transit-service/commit/ce91f2310d2cc6947e764b332c9e67182bd09e23))
* **raptor:** hold trips that lose their order over service days in separate routes ([36187e9](https://github.com/naviqore/public-transit-service/commit/36187e962dc009a192871450e617f1b9c69bc91a))
* **raptor:** hold trips that overtake one another in separate routes ([6c88a0d](https://github.com/naviqore/public-transit-service/commit/6c88a0d6f5f8d5dd57b09e3d99b0ef6014474d4c)), closes [#622](https://github.com/naviqore/public-transit-service/issues/622)
* **raptor:** keep a linked trip beside a change at another call of its trip ([86d5f80](https://github.com/naviqore/public-transit-service/commit/86d5f805a76eb496c6b1de3a4bffb9a12035a9eb))
* **raptor:** keep a route's trip unless a better one can be boarded ([1267386](https://github.com/naviqore/public-transit-service/commit/1267386749f6aa3919f14d2508c19bb5e2bd43d2)), closes [#628](https://github.com/naviqore/public-transit-service/issues/628)
* **raptor:** keep a stop's arrival on a trip apart from the one on foot ([46a3864](https://github.com/naviqore/public-transit-service/commit/46a38646718cab428212c3442e5169cf1fed1506)), closes [#628](https://github.com/naviqore/public-transit-service/issues/628)
* **raptor:** keep the legs of a connection in travel order ([f4b0fda](https://github.com/naviqore/public-transit-service/commit/f4b0fda15c643ee9559190489965b69395605636))
* **raptor:** keep the trips of another service day and the rule of the routes beside a linked trip ([b78b8e7](https://github.com/naviqore/public-transit-service/commit/b78b8e7927adc5f261a24759d05093e799c48adb))
* **raptor:** keep the trips of two service days in order over a change of time ([aa34608](https://github.com/naviqore/public-transit-service/commit/aa346081b188801fdc60179c2c23addb5abf9d6d))
* **raptor:** keep trips in order over changes of time a zone lists without a rule ([2d2fe46](https://github.com/naviqore/public-transit-service/commit/2d2fe46d120e9bd5b3e7e2320f065e1139c7b529))
* **raptor:** keep trips in order over changes of time a zone lists without a rule ([2d5c820](https://github.com/naviqore/public-transit-service/commit/2d5c820bb41554fbcab9a74c4f042c608f91f03c))
* **raptor:** link trips at their end and start, and lead with the faster of equal departures ([8e9f345](https://github.com/naviqore/public-transit-service/commit/8e9f345b54f267687cb1fce0a90adc30c11081d1))
* **raptor:** of target stops reached as early, end on the trip ([e52d59e](https://github.com/naviqore/public-transit-service/commit/e52d59e14e8e96397b7baba51ec8b7f8c63836de)), closes [#674](https://github.com/naviqore/public-transit-service/issues/674)
* **raptor:** ride the trip of every start of a journey on a route with trip transfers ([4f2ddfe](https://github.com/naviqore/public-transit-service/commit/4f2ddfefb25c8bc1f7cda1cafdc2a10e404b8466))
* **raptor:** scan the days every source time of a query reaches ([de56008](https://github.com/naviqore/public-transit-service/commit/de56008991cd33bb8130ed0bc29bdab0323c0f93))
* **raptor:** take a route's trip by time over all scanned days ([f3ac9d1](https://github.com/naviqore/public-transit-service/commit/f3ac9d130843fc822438407f7ba07650f0cc61c3)), closes [#663](https://github.com/naviqore/public-transit-service/issues/663)
* **raptor:** take an isoline's best label over all rounds ([344e2e6](https://github.com/naviqore/public-transit-service/commit/344e2e69cc3889d78117c16d86d74ef024745398)), closes [#619](https://github.com/naviqore/public-transit-service/issues/619)
* **raptor:** the same timetable gives the same answers on every start ([f308c3b](https://github.com/naviqore/public-transit-service/commit/f308c3b471d7fdb4aca4b24037524e97f2c9656f)), closes [#669](https://github.com/naviqore/public-transit-service/issues/669)
* **service:** check the validity in the time zone of the routes with trips ([de1c3b9](https://github.com/naviqore/public-transit-service/commit/de1c3b978ed232f5e639748e0252113c8538dffc))
* **service:** count the search on for a connection within the limit between whole seconds ([1acbacf](https://github.com/naviqore/public-transit-service/commit/1acbacfbefc066f6bf3a5dce51c95be0d9ff70b5))
* **service:** date the stop times of a stop by their service day ([9f40497](https://github.com/naviqore/public-transit-service/commit/9f40497d92720de896b2eb9a63ac85c0e62d0754))
* **service:** match ride legs to their calls by instant and position ([a96411e](https://github.com/naviqore/public-transit-service/commit/a96411e47949476e7d15858e082a0f7a13f7980b))
* **service:** report every connection within the limit of the two hours, or one that beats it ([85aed7c](https://github.com/naviqore/public-transit-service/commit/85aed7ce38ec22a27b49d17819efe0b0520dc988))
* **service:** route the runs of a windowed isoline without a range ([e428ce2](https://github.com/naviqore/public-transit-service/commit/e428ce2051765daee4bc78edf9429f378078566b)), closes [#619](https://github.com/naviqore/public-transit-service/issues/619)
* **service:** search again for a connection within the maximum travel duration ([d79001d](https://github.com/naviqore/public-transit-service/commit/d79001d906679fd9fa2469d3f695523e2bf2b72f))
* **service:** search on for two hours for a connection within the maximum travel duration ([73b746f](https://github.com/naviqore/public-transit-service/commit/73b746f4743c3734358037adb90a2f35a4a967c0))
* **service:** take no access or egress time at a stop when the other stop has no trips ([b308a8e](https://github.com/naviqore/public-transit-service/commit/b308a8e5c9637da212defd7468528f59c0b41ebb))
* **utils:** prune k-d tree searches on geographic coordinates ([78cb4f3](https://github.com/naviqore/public-transit-service/commit/78cb4f3410b921733982d6564d48659c7fa7d883)), closes [#664](https://github.com/naviqore/public-transit-service/issues/664)


### Performance Improvements

* **gtfs:** parse the files of a feed in blocks on several threads ([752e977](https://github.com/naviqore/public-transit-service/commit/752e97736eb3cf1f0ad6a85e16ed7008c36d7888)), closes [#665](https://github.com/naviqore/public-transit-service/issues/665)
* **raptor:** ask only of the boardings that count whether a later trip is boarded like the active one ([fd21c67](https://github.com/naviqore/public-transit-service/commit/fd21c674986974a3ebc6ebcccbbc668644f0de69))
* **raptor:** build the legs of a connection without ZonedDateTime ([41759e6](https://github.com/naviqore/public-transit-service/commit/41759e65d66196846fd5a7d9e41be9db0fb08845)), closes [#627](https://github.com/naviqore/public-transit-service/issues/627)
* **raptor:** collect the time zones of the routes once ([d60364b](https://github.com/naviqore/public-transit-service/commit/d60364b5c406eb54bd65c55651fcea1b92a0af58)), closes [#627](https://github.com/naviqore/public-transit-service/issues/627)
* **raptor:** compare the trip transfers of trips instead of following every trip named ([0ac1111](https://github.com/naviqore/public-transit-service/commit/0ac111168e6a9b1134307477f085d47ed3385de9))
* **raptor:** cover the trips of other service days by a trip no trip transfer names ([f188616](https://github.com/naviqore/public-transit-service/commit/f1886163d2b90b46843c473650807583e97c7880))
* **raptor:** hold the stops of the routes in arrays ([1c2c6cd](https://github.com/naviqore/public-transit-service/commit/1c2c6cdb40c07fb3d95ef4aecb21d4784a8d1f3a))
* **raptor:** keep the best times of the current round at hand ([7bccc36](https://github.com/naviqore/public-transit-service/commit/7bccc361cbe226e47e6516efe77f1cfebac44903))
* **raptor:** keep the marked stops in bit sets ([4b0be4a](https://github.com/naviqore/public-transit-service/commit/4b0be4af2a75a46c0204ba2df2ccaa3d783f86b3)), closes [#667](https://github.com/naviqore/public-transit-service/issues/667)
* **raptor:** keep the stop times of the trips running on a day ([6326576](https://github.com/naviqore/public-transit-service/commit/6326576572e31fd7683e075701458745da3eff33)), closes [#666](https://github.com/naviqore/public-transit-service/issues/666)
* **raptor:** keep the trips of trip transfers over the passes ([bec98e8](https://github.com/naviqore/public-transit-service/commit/bec98e822e171f3ba5a14e928fd1d87726b2f702))
* **raptor:** leave a day whose trips are all beyond a limit before reading its stop times ([cfba33b](https://github.com/naviqore/public-transit-service/commit/cfba33b60b6a3bfc9bb338d799f744704f3bea2e))
* **raptor:** limit the work of the router fixes to where they apply ([c5bc4ca](https://github.com/naviqore/public-transit-service/commit/c5bc4cab9d37b1606f68dc0e53eaca1c8f59199a))
* **raptor:** no debug logs in the route scan's inner loops ([cb4a26e](https://github.com/naviqore/public-transit-service/commit/cb4a26ea55b31e95bec37ede638757c4a2a46434)), closes [#667](https://github.com/naviqore/public-transit-service/issues/667)
* **raptor:** read the furthest trip time of a route once per query ([c2fa4b5](https://github.com/naviqore/public-transit-service/commit/c2fa4b552c8c5210e57f96e9f03f7c928339674e))
* **raptor:** read the limit of the first trip once when relaxing the footpaths of a stop ([b9f2cd6](https://github.com/naviqore/public-transit-service/commit/b9f2cd6ab8e1bed0e8617c6aff2f5293d770b2ef))
* **raptor:** scan only the routes of a stop that run on a day to scan ([3d56712](https://github.com/naviqore/public-transit-service/commit/3d56712dce67e989671a720ca64becdd65260be0))
* **raptor:** set no label beyond the best time at the target ([5d7a7af](https://github.com/naviqore/public-transit-service/commit/5d7a7aff0e0d6fc1b19ff8757c2048bee2797e14))
* **raptor:** share the leg of a ride among the connections of an isoline ([a604bda](https://github.com/naviqore/public-transit-service/commit/a604bda99f6b0e38097a3075162eea77ca052348))
* **raptor:** take over the best times of a round where they changed ([3045888](https://github.com/naviqore/public-transit-service/commit/304588895178b4add7850ac5e9310c1254ad12ab))
* **service:** ask each calendar once per day for the trip masks ([e47c895](https://github.com/naviqore/public-transit-service/commit/e47c8959aa6b42d1dd4b2cfeccd13028feb78187))
* **service:** cache 30 service days by default ([47d8093](https://github.com/naviqore/public-transit-service/commit/47d80932a83799b995f6419e0f2d130c8b413343)), closes [#666](https://github.com/naviqore/public-transit-service/issues/666)
* **service:** cut a range query off at the maximum travel duration ([aa4014c](https://github.com/naviqore/public-transit-service/commit/aa4014cd148e490e1a4c78fa4fbc842d49f11f30))
* **service:** find the start of a trip's service day once per trip ([63b305a](https://github.com/naviqore/public-transit-service/commit/63b305a4bd78bbb1802138e5efa7acc8276f653b)), closes [#627](https://github.com/naviqore/public-transit-service/issues/627)
* **service:** map a ride of an isoline once ([d160adf](https://github.com/naviqore/public-transit-service/commit/d160adf97d75a39f9e2e7fd861cf67c8468eeb26))
* **service:** map each trip of an isoline once ([968d9f9](https://github.com/naviqore/public-transit-service/commit/968d9f9812596ee1b0a70007eeed11c44fbcc23e)), closes [#627](https://github.com/naviqore/public-transit-service/issues/627)
* **service:** search twenty times at a time before the time windows ([d698ac3](https://github.com/naviqore/public-transit-service/commit/d698ac3f72a7160148aa3679c60ebfd89a5d5215))
* **service:** sort an isoline's stops by times read once ([8faf50e](https://github.com/naviqore/public-transit-service/commit/8faf50ee358cefe09a7424faffa17f2248d18c4f)), closes [#627](https://github.com/naviqore/public-transit-service/issues/627)
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([760cba1](https://github.com/naviqore/public-transit-service/commit/760cba146b5069049f54eeef8dd36c89bd50b944))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([6bb9cf6](https://github.com/naviqore/public-transit-service/commit/6bb9cf615005319f1283c2044b6ddaaa62ac4a5b))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([7928dd6](https://github.com/naviqore/public-transit-service/commit/7928dd605eeaf81ca27f79cd8f8a6d48f668223a))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([67ea238](https://github.com/naviqore/public-transit-service/commit/67ea238061081d95716ef4ed1de412203d3ec9f7))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([ea31050](https://github.com/naviqore/public-transit-service/commit/ea310507a440ee21eedc4291a176afd61bfae017))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([bf8d301](https://github.com/naviqore/public-transit-service/commit/bf8d301c55db293a1869445929ea6e5d34b9d475))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([ebe0b4e](https://github.com/naviqore/public-transit-service/commit/ebe0b4e7465d6cd4f926abc7f014dccee7d42631))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([bb5c633](https://github.com/naviqore/public-transit-service/commit/bb5c6338d38d4e0191b16baeeb20b974fcd02c5f))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([2bede30](https://github.com/naviqore/public-transit-service/commit/2bede303398cd6a295ddaf5f35736e1de0cd92df))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([04456fd](https://github.com/naviqore/public-transit-service/commit/04456fde23a82d5e77e3fa321ba04c70c9c9ddf1))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([8f0e509](https://github.com/naviqore/public-transit-service/commit/8f0e509b7932168d087557b74b627d1ac97500d3))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([eea432d](https://github.com/naviqore/public-transit-service/commit/eea432d833a73674acf8bed096a8f64274ebe605))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([e2dffdd](https://github.com/naviqore/public-transit-service/commit/e2dffdd61db3c6fe2a20f7132506cd6973b5f9dd))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([a239975](https://github.com/naviqore/public-transit-service/commit/a239975b18580518aa3edd9213a33d1595c12c76))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([f83b0f3](https://github.com/naviqore/public-transit-service/commit/f83b0f3d90495e8943503695ef464ff1dac66086))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([4ce0482](https://github.com/naviqore/public-transit-service/commit/4ce048253c47075ac23c205fb7bdee69af571425))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([f44bd61](https://github.com/naviqore/public-transit-service/commit/f44bd6136b569742d8905c57a00ea2d3f7f8be88))
* speed up connections and isolines, most over a time window ([#678](https://github.com/naviqore/public-transit-service/issues/678)) ([a0efe50](https://github.com/naviqore/public-transit-service/commit/a0efe506380ac1a7394a5346c6144b9be610114c))


### Documentation

* describe linked trips, the trip transfers of each trip and the starts on routes with rules ([6d081f9](https://github.com/naviqore/public-transit-service/commit/6d081f913decef10e1bd86cf89a76667784f130d))
* describe the calls a vehicle continues between ([fa80cbc](https://github.com/naviqore/public-transit-service/commit/fa80cbca97305e17dd28a1a1b3a2a8bf6f6e32ee))
* describe the routes of a stop that the stop times of a day hold ([df30824](https://github.com/naviqore/public-transit-service/commit/df30824e288882d2dbff80733994b623bffa5301))
* describe the routing of connections and isolines ([a202c77](https://github.com/naviqore/public-transit-service/commit/a202c77f31e14c0c43691d1c60a50a6c258e3f75)), closes [#667](https://github.com/naviqore/public-transit-service/issues/667)
* describe the trip transfers of later trips, starts of isolines and staying on board ([31544d6](https://github.com/naviqore/public-transit-service/commit/31544d64603cd6fac08a654803746d1a40c0ad9b))
* move the conventions of the configuration to the agent instructions ([c9c3c60](https://github.com/naviqore/public-transit-service/commit/c9c3c60a4c329b51bce5baecf9f199aeb61f043b))
* name the rule at the calls a vehicle does not continue between ([11242d4](https://github.com/naviqore/public-transit-service/commit/11242d4a6d133c24f9e82254cdfd439f25026baa))
* say how the router tells the linked trip of the next service day ([e14fbb4](https://github.com/naviqore/public-transit-service/commit/e14fbb463a876a8936b4fd4aba06345e569a69b2))
* say what an isoline reports, the JDK to build with and where a release is published ([55e500d](https://github.com/naviqore/public-transit-service/commit/55e500d122b4858e150cffaddd6a404365c680ef))


### Code Refactoring

* **app:** bind the service's properties to AppProperties ([1b1bf33](https://github.com/naviqore/public-transit-service/commit/1b1bf33c796eb03b7c47a77ef6126e41a0873f61)), closes [#265](https://github.com/naviqore/public-transit-service/issues/265)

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
