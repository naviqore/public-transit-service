# Routing

How connections and isolines are routed: the queries of the RAPTOR router, what the public transit service adds to
them, and the options of both. The router is `naviqore-raptor` (`RaptorAlgorithm`), the service
`naviqore-public-transit-service` (`PublicTransitService`), which the application exposes over REST.

## Terms

| Term                      | Meaning                                                                                                                                                                                     |
|---------------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Connection                | A journey from an origin to a destination: rides on trips, walks between stops, and at the service also the walk from the origin and to the destination.                                    |
| Trip, ride                | A trip is a run of a vehicle along a route; a connection rides a trip from one stop to another.                                                                                             |
| Transfer                  | A change between rides: at the same stop, after its same stop transfer time, or on foot to another stop. A connection with _k_ rides has _k − 1_ transfers.                                 |
| Transfer rule             | A rule of the timetable for the transfers at a stop or between two: for all trips, or for particular routes or trips, with a time of its own, staying on board or not possible.             |
| Pickup, drop-off          | Whether a trip picks up and sets down passengers at a stop: it is boarded only where it picks them up, and left only where it sets them down.                                               |
| Round                     | RAPTOR finds the connections with one ride more in each round: round _k_ those with _k_ rides, round 0 the walks from the source stops.                                                     |
| Departure / arrival query | The time type: a departure query asks for connections leaving at or after a time, an arrival query for connections arriving at or before it. The router searches an arrival query backward. |
| Source and target stops   | The stops the search starts from, with the time at each, and the stops it ends at, with the walk from each. For an arrival query, the source stops are where connections arrive.            |
| Beats (Pareto-optimal)    | One connection beats another if it is no worse in each criterion and better in one. A connection no other one beats is Pareto-optimal.                                                      |
| Time window               | A duration after the time of a departure query (before the time of an arrival query). It is the _range_ of the RAPTOR paper.                                                                |
| Isoline                   | The best connection to each stop from a stop or a location (to it, for an arrival query).                                                                                                   |
| Travel time               | From leaving the origin to reaching the destination. Waiting at the origin before the first ride does not count when one can leave later.                                                   |

## The queries of the router

The router answers the queries of the RAPTOR paper
([Delling et al., Transportation Science 2015](https://doi.org/10.1287/trsc.2014.0534)), each for a departure or an
arrival query, chosen by the time type:

| Query                  | Paper               | Answer                                                                                                                                                                                    |
|------------------------|---------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `connectionQuery`      | RAPTOR              | The connections no other one beats in arrival (departure, for an arrival query) and number of rides: the earliest arrival for each number of rides, each with fewer rides arriving later. |
| `connectionRangeQuery` | rRAPTOR             | The connections leaving in the time window (arriving in it) that no other connection beats in departure, arrival and number of rides.                                                     |
| `isolineQuery`         | RAPTOR, one-to-all  | The connection of the earliest arrival (latest departure) at each stop; of equally early ones, the one with the fewest rides.                                                             |
| `isolineRangeQuery`    | rRAPTOR, one-to-all | The connection with the shortest travel time to each stop among those leaving in the time window (arriving in it); of equally short ones, the one leaving earliest (arriving latest).     |

The router routes from stop to stop. The way from the origin to the source stops and from the target stops to the
destination, the first and the last mile, is the caller's: the source stops come with the time at each, the time at
the origin plus the walk to the stop (less it, for an arrival query), and the target stops with the walk from each to
the destination (from the origin to each). The router knows the first and the last mile only as these times and walks,
held as maps of stops; the service computes them (see [The service](#the-service)). A time window applies to all source
stops alike, so it is a window at the origin.

### Examples

Route 1 leaves A at 08:00, 08:15, 08:30 and every 15 minutes, and reaches B five minutes later. Route 2 leaves B at
08:21 and every 30 minutes, and reaches I five minutes later. There is no same stop transfer time.

- **`connectionQuery`**, departing from A at 08:00 to I: `08:00 → 08:26` with two rides. It takes the first trip it
  can catch and waits at B for route 2; leaving at 08:15 arrives as early. The service reports `08:15 → 08:26`, see
  [Optimized travel time](#optimized-travel-time).
- **`connectionRangeQuery`** over 30 minutes from 08:00: `08:15 → 08:26`. The connection at 08:00 is beaten by the one
  at 08:15, which leaves later and arrives as early.
- **`connectionRangeQuery`** over 10 minutes from 08:00: no connection. The only one leaving in the window, at 08:00,
  is beaten by the one leaving at 08:15, after it.
- **`isolineRangeQuery`** over 30 minutes from 08:00: I with `08:15 → 08:26`, 11 minutes, the shortest of the window;
  `isolineQuery` at 08:00 reports I with `08:00 → 08:26`, the earliest arrival.

### Connections over a time window

The range query reports the connections that leave in the window and that **no other connection beats, also one
leaving after the window** (arriving before it, for an arrival query). These are the connections that the queries at
every time in the window find together, each leaving as late as its arrival allows, kept if they leave in the window.
So the windows that follow one another give the connections of a longer one, and a window shorter than the headway may
hold no connection worth taking, as in the example above.

### Isolines over a time window

The isoline range query reports for each stop the **shortest travel time among the connections that leave in the
window**. A connection leaving after the window does not count: it would take the place of the best one leaving in it.
So where a connection walks from a source stop in the window to a trip that calls at the source stop itself only after
the window, it keeps the walk rather than ride the trip from the source stop.

### Connections on foot alone

A connection without a ride, a walk from a source stop to a target stop, can leave at any time. A query reports it at
its time, a range query once, leaving at the start of the window (arriving at its end).

## How the router works

### RAPTOR

RAPTOR works in rounds. Round 0 walks from the source stops. Each round _k_ then scans the routes passing the stops
improved in round _k − 1_, rides their trips to the following stops, and walks from the stops it reached on a trip.
For every stop and round it keeps a label: how the stop was reached, and when. A stop is improved if it is reached
earlier (later, routing backward) than in any round before; only improved stops continue in the next round. Labels
that cannot beat the best arrival at the target, or that exceed the maximum travel duration, are dropped: a round sets
no label beyond the best arrival at the target as it is when the round starts, boards no trip that leaves after it,
and drops the labels that its own arrival at the target beats when it ends.

A trip boarded at a stop is ridden until a stop reached in the round before allows boarding a better trip there,
which then replaces it. The trip boarded must be better: a label that comes in time for the trip ridden may, once the
transfer time is added, only come in time for a later one, or none.

The trips are those running on the days a query scans: the days around its date that `daysToScan` gives, and also the
days its later source times and, for a range query, its window reach, later ones departing and earlier ones arriving,
so that a window of any length finds what consecutive shorter ones find together. The date of a query, and the dates its
source times and window reach, are those they fall on in the time zone of the timetable, whatever offset the query
writes the time in, so that the same instant gives the same answer, also over a night when the clocks change and the day
is an hour shorter or longer; if the routes have several time zones, they are the dates in the query's offset. Of the
days around the date of a query, the day before (routing backward, the day after) is scanned only if one of its trips
runs at the time of the query or later (earlier): a trip of the day before after midnight, or a trip of the day after
before midnight, as GTFS counts the times of the day daylight saving time starts from 23:00 of the day before. Routing
backward, the trips of the day after are not even read before the day begins. The stop times of a day hold only
the trips running on it, route by route, which the router caches per day, and for each stop the routes at it that run
on the day: most routes of a timetable do not run on a given day, so a round scans the routes at the stops it marked
without reading those. The trips of a route keep their order at every stop, since trips that overtake one another are
held in separate routes, so the trip to take at a stop is the first one leaving at or after the label (routing
backward, the last one arriving at or before it): read one after the other on a route that runs fewer than 64 trips on
the day, and found by binary search on one that runs 64 or more. The order holds over service days too: a trip after
midnight of one day runs among the first trips of the next, and is held in a separate route if one of them leaves with
it or before it and arrives earlier. Service days are not always whole days apart: GTFS counts the times of a service
day from twelve hours before its noon, so the day daylight saving time starts begins an hour less than a day after the
day before, and the day it ends an hour more. The order holds for each distance that the changes of time of the zone of
the route give: those in its rules, and those while the timetable is valid, as a zone has no rule for a change it makes
once or by another calendar, such as Morocco, whose changes follow Ramadan. Of trips of two days leaving together, the
one of the earlier day is taken.

### Arrivals on a trip and on foot

A stop is reached on a trip, on foot or at the start, and these arrivals serve differently:

- **Boarding** a trip is possible right after an arrival on foot or at the start, but only after the same stop
  transfer time after an arrival on a trip, at least the minimum transfer duration of the query. So arrivals are
  compared for boarding with an arrival on foot counting that time earlier.
- **Walking** on is only possible after an arrival on a trip: a connection never walks twice in a row.
- **Ending** at a stop, at a target stop or as an isoline, counts the arrival as it is. Of target stops reached
  equally well, a connection ends at one reached on a trip rather than walk on to another, such as from a platform to
  its station, which a feed may join to it by a transfer of no time.

So each stop keeps two best arrivals: the best for boarding and the best on a trip. A trip arriving after a walk that
was earlier for boarding is still the arrival to walk on from: the walk cannot be continued, and the transfers do not
make up for it, since they are generated within a walking radius, so a stop reached on foot from one stop is not always
reached on foot from the stops beyond it. A stop is reported at its earliest arrival of all, on a trip or on foot.

A walk between two stops takes the time the transfer gives for its direction, which may differ from the walk back:
routing backward, the router follows the transfers to a stop, not those from it.

### Transfer rules

The transfers of a stop, its same stop transfer time and its walks, apply to all trips. A stop can refuse transfers:
no trip reached there is then changed for another at the stop, though a walk from it is not refused, as it is no change
at the stop. Two stops can refuse the walk between them, generated or not. A trip is boarded only where it picks up
passengers and left only where it sets them down; the trips of a route that do so at different stops are held in
separate routes, as are trips that overtake one another.

A trip transfer is a rule for particular routes or trips: from the trips of a route, or a trip, arriving at a stop to
the trips of a route, or a trip, departing from the same stop or another one. It allows the transfer in a time of its
own, refuses it, or lets the rider stay on board while the vehicle continues as the departing trip. Of the rules for a
pair of trips, the most specific applies, as GTFS ranks them: the one naming both trips, a trip and the other route, a
trip, both routes, a route; where none applies, the transfers of the stops do. At one stop, the time of a rule is a same
stop transfer time, at least the minimum transfer duration of the query; between two stops it is a walk, no longer than
the longest walk of the query, to which that duration is added. Staying on board takes no time and no minimum, but is a
ride of its own, so a transfer. It needs no pickup or drop-off where the vehicle continues, as the rider neither alights
nor boards: the arriving trip reaches the stop then only to stay on board, with no arrival there to change or walk from,
and the departing trip is boarded there only by staying on board. Where the departing trip leaves from another stop than
the arriving one ends at, staying on board is no walk either: the connection goes on with the ride of the departing trip
from its stop. A vehicle continues as the trip of the same service day, or as that of the next service day if it leaves
earlier in the day than the vehicle arrives, as GTFS links trips: the departing trip of another day is another vehicle,
however soon it leaves, so the next most specific rule applies to it. The router tells that a trip leaves earlier in the
day by its leaving less than 12 hours after the vehicle arrives: GTFS has a linked trip leave close to the arrival, and
a trip of the next day leaving about a day later is another vehicle, also when a realtime update has the vehicle arrive
later than that trip leaves, as when the trip of its own day is canceled. The vehicle continues from the last call of
the arriving trip at the stop as the departing trip from its first call there, as trips are linked from the last stop of
one to the first stop of the next; at the other calls of a route that calls at the stop twice, the next most specific
rule applies too.

Rules that differ by trip do not fit the labels of a stop: a restrictive rule, which refuses the transfer or takes
longer than the stop, would hide an arrival on another route that transfers as the stop allows. So the router keeps
the trips of such rules apart:

- **Slots.** A trip of a route with restrictive rules at a stop reaches a slot of the stop, not the stop: an index
  after the stops, with the id, routes and walks of the stop. The routes at the stop board from the stop and from its
  slots, as the stop allows, except a route that a restrictive rule of the trip in the slot changes to; a walk from a
  slot to a stop where such rules end lands in a slot there too.
- **Boarding by rule.** Where a trip with rules passes the stop they start at (routing backward, end at), the router
  finds the trips that each rule lets the rider board, at each call of their route at the stop, since a trip missed at
  one call may be caught at a later one, and boards them in the next round, between two stops after the walk the rule
  gives. As one trip may refuse a transfer that a later one allows, it also looks at the later trips of the route that
  could be boarded where the trip was, on every day it scans; after a trip boarded by a rule, at those that rule allows
  too. Of the trips found so, the one boarded earliest counts, unless the trips may lead further one than another: where
  rules name trips of the route, and rules from the route changed to name trips in turn, a later trip may change to a
  trip that changes on where the earlier one does not. Then the trip found for every trip a rule names is boarded, and
  the earliest of those found for the trips no rule names, which change alike, so that leaving earlier finds what
  leaving later finds. A later trip boarded so between two stops walks, or stays on board, as its own rule tells. A trip
  no rule applies to changes as the stop allows. The trip a rule lets the rider board depends on the timetable and the
  options of the query alone, so a range query finds it once and keeps it for its passes.
- **Which boardings are kept.** A trip boarded at a stop may change to every later trip of its route, a trip boarded
  by a rule only to those the rule allows. So an earlier trip is only as good as a later one if it may change to every
  trip the later one may: if it was boarded at a stop, or by the same rule from the same trip at the same stop, of the
  same day where the rules let the rider stay on board, as a vehicle continues as the trips of one day alone. Else the
  scan of the route rides both on, whether boarded by rule or at a stop, and finds the changes of each. A query of one
  pass boards no trip by rule where the labels at the stop already board it or an earlier one.
- **When a search ends.** A boarding by rule runs the next round, also if the arrival it follows improved no stop. A
  pass makes each boarding by rule once: the same trip, boarded at the same stop by the same rule from the same trip
  at the same time. Made again in a later round, it would only ride the same trip with more transfers. So a search
  ends when no stop improves and no new boarding by rule waits, also where rules lead in a circle in no time.

Any other rule, staying on board or taking no longer than the stop, hides nothing: its arrivals stay at the stop, and
the rule only adds the faster change. A target stop or an isoline takes the best arrival at the stop or in its slots.
The rules cost only where they apply: the routes and stops without rules are scanned as before.

### Range queries (rRAPTOR)

A range query runs one pass of RAPTOR per time in the window at which leaving the source stops just catches a
trip, from a source stop or after walking from one, the latest first. The labels and best times of a pass are kept for
the next: whoever leaves earlier can wait, so a later departure's label bounds every earlier one, and a pass only
continues from what it reaches earlier than the passes before. Only the first pass routes the whole network.

The best times are kept per round, as in the paper: the best time of a round is the best of that round and the rounds
before it, over all passes so far. A single best time over all rounds would let a later departure with more rides prune
an earlier one with fewer, which is a connection of its own. A round takes over the best times of the round before it
only at the stops where they changed since it last did, so a pass costs what it improves, not the number of stops.

- For **connections**, a first pass leaves at the end of the window: it finds the best connections leaving after the
  window, which bound the passes in the window but are not reported. Each pass then records where it reaches the
  target better than every connection found with as many rides or fewer, and keeps those that leave in the window. So
  no connection is reported that one leaving after the window beats, even if only by leaving later for the same
  arrival, which no pass in the window would see.
- For **isolines**, the first ride of a pass must leave in the rest of the window. After each pass, every stop it
  improved takes its arrival there less the start of the pass as travel time, if that is no longer than the stop's
  shortest so far.

A source stop that a walk from another source stop reaches earlier, in its pass or in one before, keeps its own start
next to the walk: it walks on from its start, since a walk does not continue a walk.

For isolines, a journey starts at a source stop or after a walk from one, and each such start has a window of its own:
its first ride leaves until that window ends. So an earlier start at a stop does not stand for a later one there, whose
window ends later, nor for an arrival on a trip or after one, which has no window and may board a trip leaving after
it. A stop a journey starts at therefore keeps every start of a pass, those at the same time as one, and boards its
first ride after the earliest that is in time for a trip; besides them it keeps the best arrival that starts no
journey, per round as the best times. On a route with transfer rules, it rides the trip of every start, since a later
trip may change where the earliest may not. The isolines from several source stops so reach what the isolines from
each of them reach. This costs only at the stops a journey starts at.

A query without a window is a range query of one pass: its best times need not be kept per round, since its rounds
only improve on the ones before them.

## The service

The service answers connection and isoline queries between stops and locations, and adds to the router:

- **First and last mile.** For a location, the stops within the walk search radius, each with the walk to it and the
  access and egress time; for a stop, the stop and its children. The walks become the walk legs of the connections,
  except a walk that takes no longer than `walkDurationMinimum`, without the access or egress time. A walk leg takes
  the access or egress time at its stop, so it meets its ride, as a walk between stops takes it at both ends.
- **A stop that no trip calls at** is unknown to the router. A query from or to it is searched as one between two
  locations, so the stops within the radius take its place. A stop at the other end still takes no walk and no access
  or egress time, nor do its children within the radius.
- **Times of a connection.** A connection leaves the origin and reaches the destination at the times its time window and
  its maximum travel duration apply to: at a location, its first ride's departure less the walk and the access time, and
  its last ride's arrival plus the egress time and the walk, also where the walk is no leg of its own. They and the
  walks to and from the rides are given on the clock of the agency of the ride they meet, at their instant, also where
  the clocks change between them and the ride.
- **Direction.** An arrival query swaps the origin and the destination, so that the router searches backward from the
  destination.
- **Maximum travel duration** of whole connections, first and last mile included. The service filters the connections
  by it. The router measures it from the time at the source stops, waiting included, so the service passes it to the
  router only for a range query: each pass of one starts when its connections leave, and the router ends the pass that
  long after, so the query reaches no further than a connection within the limit does.
    - **Connections without a time window.** The query finds the earliest arrival for each number of rides, so a
      connection that takes too long hides a shorter one that leaves later. One within the limit arrives no earlier
      than the one that takes too long, so it leaves no earlier than that arrival less the limit: the service searches
      again from that time, as long as a search finds a connection that takes too long, up to two hours after the time
      of the query. Where few connections run, each search skips the time in which none within the limit can leave.
      Where one connection after the other takes a little too long, the searches get on slowly: after twenty of them,
      the service searches the rest of the two hours as time windows. So for every connection within the limit that
      leaves in the two hours after the time of the query, the query reports that connection or one that beats it, which
      arrives no later with no more rides and may leave after the two hours. It reports none only if none leaves in
      them; whether one leaves later, a time window tells, which searches as far as it reaches. The two hours count from
      the time of the query, in the whole seconds the router searches in, and only for the searches that follow the
      first: the first one reports a connection within the limit whenever it leaves.
    - **Connections over a time window** need no further search: the range query finds the latest departure for every
      arrival in the window.
    - **Isolines without a time window** are filtered only: an isoline reports the earliest arrival at each stop, and
      leaves out a stop whose earliest arrival takes too long, also where a connection that leaves later reaches it
      within the limit. An isoline over a time window reports the shortest travel time among the connections leaving
      in the window, so it finds that connection: it is the query that tells whether a stop is reached within the
      limit by any connection of a period. Connections over the same window do not, since they leave out a
      connection that one leaving after the window beats.

The time window chooses the query of the router:

| Service query | Without a time window                                          | With a time window     |
|---------------|----------------------------------------------------------------|------------------------|
| Connections   | `connectionQuery`, then optimized travel times (on by default) | `connectionRangeQuery` |
| Isolines      | `isolineQuery`                                                 | `isolineRangeQuery`    |

The connections of an isoline share the rides they have in common: a ride is one leg, which the router reconstructs and
the service maps once, for all the connections that take it.

### Transfers of the timetable

The service hands the transfers of the timetable (GTFS `transfers.txt`) to the router: a transfer for all trips as a
walk between two stops or the same stop transfer time of one, and a transfer for particular routes or trips as a trip
transfer, from and to the sub-routes of its routes that call at its stops. A transfer for a station applies to its
stops, unless one for the stops themselves is given.

| `transfer_type`     | For all trips                                      | For particular routes or trips                   |
|---------------------|----------------------------------------------------|--------------------------------------------------|
| 0 recommended       | the transfers of the stops                         | the time of the stops, even where they refuse it |
| 1 timed             | a walk or a same stop transfer time of no time     | no time                                          |
| 2 minimum time      | a walk or a same stop transfer time of its time    | its time                                         |
| 3 not possible      | refused at the stop, or the walk between the stops | refused                                          |
| 4 in-seat           | –                                                  | staying on board                                 |
| 5 in-seat forbidden | –                                                  | the time of the stops, even where they refuse it |

The query's minimum transfer duration applies to all but staying on board. A trip is boarded where its `pickup_type`
is not 1 and left where its `drop_off_type` is not 1: a pickup or drop-off arranged by phone or with the driver is
possible. Staying on board needs neither.

The GTFS reader skips a row of `transfers.txt` it cannot apply with a warning, as it skips such rows of the other
files, and logs how many it skipped: a row that is invalid as GTFS defines it, such as one of the in-seat types at a
station (`location_type` 1) or one at a boarding area, and a row that names a call the schedule does not have, such as
a trip at a stop whose stop time has no times and is skipped. The other rows still apply.

A value that does not follow the format GTFS specifies for its field fails the reading of the feed instead, in every
file: a code written as a decimal such as `1.0`, a code GTFS does not define, a date, time or number that is not one,
or an empty id. The `GtfsFormatException` names the file, the number of the record counted from the first after the
header, the fields that identify it, and the field and its value, such as
`Invalid location_type '1.0' in record 205 of stops.txt (stop_id=Parent8591059)`. A file that lacks a column the
reader requires fails at its header, such as `Missing required column transfer_type in transfers.txt`.

### Optimized travel time

A connection of `connectionQuery` takes the first trip it can catch, so it may leave earlier than its arrival needs.
Without a time window, the service therefore queries the router again for each connection, in the other direction:
backward from its arrival, with as many rides at most and a travel time no longer than its own, which finds the latest
departure that still arrives as early. For an arrival query it is the other way round: forward from the departure, the
earliest arrival. In the example above this turns `08:00 → 08:26` into `08:15 → 08:26`. The second query is bounded by
the connection's travel time and only routes what can improve on it.

The query in the other direction ends at the source stops, with the time at each turned into a walk relative to the
earliest of them (the latest, for an arrival query), so that it ranks departures from the origin as the first query
does. A query with a time window does not need it: the range query reports the latest departures in the window anyway.
It is switched by `ServiceConfig.optimizeTravelTime`, `naviqore.service.optimize-travel-time` in the application.

### Travel modes

A timetable lists its travel modes (`Timetable.getTravelModes()`), each with an id, a name in the language of the
timetable and a category, and each route has one of them. The ids and names are the timetable's own, such as an
express train beside a regional one; the category is one of a fixed set after the vehicle modes of Transmodel, `BUS`,
`TRAM`, `RAIL`, `SHIP`, `SUBWAY`, `AERIAL_LIFT`, `FUNICULAR`, `COACH`, `AIR` and `OTHER`, by which a client chooses
icons and filters across timetables whose travel modes differ. The service lists the travel modes of the routes with
trips in the order of the timetable (`ScheduleInformationService.getTravelModes()`, `travelModes` of `GET /schedule`),
and a query chooses among them by their ids (`travelModes`): none, the default, are all, and an id that is not one of
them fails the query, which the application refuses with 400.

The router numbers these travel modes from 0, at most 64, and a query gives it the bit mask of those it rides: the trip
mask provider masks the trips of the other travel modes when it masks the trips of a day, which the router does once
for the stop times of the day it caches for the mask, and a realtime layer leaves out its trips of the other travel
modes when it builds their stop times of the day. A query of all travel modes has the mask of one of none, so that they
share the stop times the router caches.

A GTFS feed has a travel mode for each group of route types, with the ids of the travel modes of 5.x. An extended route
type of the Hierarchical Vehicle Types (HVT) has the travel mode of the basic route type `RouteTypeMapper` maps it to,
such as a coach or taxi service that of a bus, and an air service that of an aerial lift.

| Id            | Name        | Category      | `route_type`         |
|---------------|-------------|---------------|----------------------|
| `BUS`         | Bus         | `BUS`         | 3 bus, 11 trolleybus |
| `TRAM`        | Tram        | `TRAM`        | 0 tram, 5 cable tram |
| `RAIL`        | Rail        | `RAIL`        | 2 rail, 12 monorail  |
| `SHIP`        | Ship        | `SHIP`        | 4 ferry              |
| `SUBWAY`      | Subway      | `SUBWAY`      | 1 subway             |
| `AERIAL_LIFT` | Aerial lift | `AERIAL_LIFT` | 6 aerial lift        |
| `FUNICULAR`   | Funicular   | `FUNICULAR`   | 7 funicular          |

### Realtime

The service answers with its schedule alone, or with a realtime update of it. `PublicTransitService.withRealtime()`
builds the service anew with the current update, which the realtime repository of `ServiceConfig` reads, such as a GTFS
Realtime feed; the service itself does not change, so it answers until the new one replaces it. The application builds
the service with the current update when it starts and after each update of the static feed, and updates it by
`naviqore.gtfs.realtime.update-cron`; the realtime updates go on while an update of the static feed builds the service.
It downloads the feed within 30 s, so at the start, a feed that does not answer delays the first answer by up to 30 s.
If the feed cannot be read, is older than the newest feed read before, such as from a cache, or of the same time, the
application reads that one again, for the schedule of the service: the service answers as before, also after an update
of the static feed. If that feed names another `feed_version` than a new schedule, a feed that fits the new schedule
replaces it, even an older one; until then, and at the start until a feed is read, the service answers as scheduled. The
application tells the time of a feed by its header and reads the trip updates only of the feed it answers with, once for
a schedule, and does not parse a feed of the same bytes as the newest again. Once the realtime feed has switched to a
new version, a schedule of the version before keeps the service on the last update of that version, so the static feed
is best updated just after the switch (see `naviqore.gtfs.static.update-cron` in `application.properties`). An update
holds the whole realtime state, not the changes since the one before. It does not expire: the service answers with it
until a newer one replaces it, however old it gets, so a monitor should check `realtimeUpdatedAt` of `GET /schedule`.

- **Trips of an update.** An update names trips of the timetable on a service day: canceled, deleted, or expected at
  each of their stops at a time, or skipping a stop. A deleted trip is canceled and not shown, such as one replaced by
  another. A trip the update changes does not run as scheduled that day, but as a realtime trip of its own at the
  expected times, which a realtime layer over the router holds in a route beside the route of its sub-route, see Cost
  below. The transfer rules of a trip apply to its realtime trips as well, whatever their service days, as they do to
  the trips of the timetable: a feeder that arrives after midnight and a trip that departs on the next service day keep
  their rule when both are late. A trip the update expects as scheduled runs as scheduled.
- **Realtime mode.** A service with a realtime feed applies it to every query: nothing else is to be set. A query may
  set `realtimeMode`: `REALTIME`, the default, takes the update, `SCHEDULED` leaves it out, as if the service had no
  update: the trips run at their scheduled times, canceled ones and skipped stops included, and the answer has no
  expected times, so a connection may not work in reality; it is meant for planning ahead and for comparisons. Without
  an update, `REALTIME` answers as scheduled as well, without an error. There is no mode that routes as scheduled and
  gives the expected times. With `SCHEDULED`, the query routes with the router alone, without the realtime layer: the
  router has the mode as the flag `realtime` of its `QueryConfig`, false for `SCHEDULED`, as it routes either with its
  layer or without.
- **Routing** takes the expected times. A skipped stop is neither boarded nor left, and a canceled or deleted trip is
  not ridden.
  The time window, the maximum travel duration, which connections beat others and their order apply to the times a
  connection is routed by, the expected ones.
- **Times of an answer.** `departureTime` and `arrivalTime` are the planned times, as without realtime data. A stop time
  of a trip with realtime data has its expected times beside them, `expectedDepartureTime` and `expectedArrivalTime`,
  which may equal the planned ones; a trip without realtime data, a canceled trip, a stop the data has nothing on and an
  answer of `SCHEDULED` have none. A walk is shifted as the ride that times it: the ride it leaves from as that arrives,
  else the ride it reaches as that departs, else the nearest ride before it, else the one after it; it has expected
  times if that ride has an expected time at the stop, which it has not if its trip has no realtime data or the data has
  nothing on the stop. A connection and the stop of an isoline expect their departure as their first ride expects its
  departure and their arrival as their last ride expects its arrival, each only if that ride has that expected time. As
  a connection is routed by the expected times, its planned times may not make a connection by the schedule, such as a
  transfer to a trip that leaves before a feeder arrives as planned, but after it arrives as expected.
- **Stop times of a stop** (`/schedule/stops/{stopId}/times`) are, with `REALTIME`, those whose expected time, or
  planned time without one, lies in the window, in the order of these times; a canceled trip is given at its planned
  times, as `getTripById` of `ScheduleInformationService` gives it, and a deleted trip not at all, nor by `getTripById`
  on that day. With `SCHEDULED`, they are those planned in the window.
- **State of the data.** `GET /schedule` gives it once, not each answer: `scheduleVersion`, the `feed_version` of
  `feed_info.txt` if the feed has one, `scheduleLoadedAt`, when the service loaded the schedule, and
  `realtimeUpdatedAt`, when the realtime feed created the update the service answers with, if it has one;
  `getScheduleVersion()`, `getScheduleLoadedAt()` and `getRealtimeUpdatedAt()` of `ScheduleInformationService` in Java,
  each absent where the service does not tell.
- **GTFS Realtime.** `GtfsRealtimeReader` of `naviqore-gtfs` reads the trip updates of a feed in its protocol buffer
  format, as a full dataset. An update names its stop time by its `stop_sequence`, which tells the visits of a trip to
  the same stop apart, or else by its `stop_id`; the schedule keeps stop sequences up to 65 534, which order the stop
  times of a trip at the same time, beyond that in the order of the file, and an update of a higher one is matched by
  its `stop_id`, if it names one, though not to a stop time whose stop sequence the schedule keeps as another. A delay
  is propagated to the following stops up to the next update, through a skipped stop but not past one without data; the
  stops from there on, and those before the first update unless the trip has a delay of its own, have no data: the trip
  is routed there as scheduled, without expected times. Where an update gives only the arrival or the departure of a
  stop, the other takes its delay. The times no update gives are moved earlier where needed to keep them in order, a
  departure to its scheduled time if the trip arrives before it, as it may make up its delay during the stop, though not
  by a stop without data, whose times are scheduled, so that a delay of the trip before it is kept; a time an update
  gives is not moved by one taken or propagated. The times of updates that run backward are moved later, and a time up
  to 15 minutes before the start of the service day, such as that of a trip expected early that leaves just after it, to
  the start; a stop without data whose times are moved has them as expected times, as the trip is routed at them, so
  that its stop times, its connections and the stop times of its stops agree; so has a stop without data after a stop
  the trip is expected to leave later than the scheduled time of the stop, as it is moved to that departure. A time, as
  given or propagated before any is moved, more than 15 minutes before the start, or more than 12 hours before or after
  its scheduled time, is of another day, such as with a `start_date` a day late or early: the trip runs as scheduled,
  and the reader warns of it. An update of another stop of the same station, such as another platform, or with an
  `assigned_stop_id`, updates the times at the scheduled stop: the trip is routed and shown at its scheduled stops.
  Trips the feed adds, duplicates or replaces are not read; the reader logs how many updates it left out for which
  reason. The feed has to refer to the version of the static feed the service is built from, since it names its trips by
  their ids: a feed whose header names another `feed_version` than the schedule is refused, so that the service keeps
  the update before, and a feed or schedule without a version is read. A feed without the `timestamp` of its header is
  refused too, as the service tells by it whether an update is newer and how old it is, and so is one with a `timestamp`
  before 1970 or after the year 9999, such as in milliseconds, which no later feed could follow. A trip update without
  `start_date` is of the service day on which the trip runs closest to the first time the update gives for a stop,
  unless that is days from the time of the feed, such as the time 0, which leaves the trip as scheduled with the
  warning, or, if it gives none, as it cancels the trip or gives delays only, closest to the time of the feed, as GTFS
  Realtime suggests; such an update of a trip that runs many hours later may be of another day, so a feed should give
  the `start_date`.
- **Cost.** An update does not build the router again, which takes seconds on a large feed, but a realtime layer over it
  (`RealtimeLayer` of `naviqore-raptor`): the layer holds the realtime trips in realtime routes beside the routes of
  their scheduled trips, numbered and ordered among the routes of the router as a router built with them would, so that
  a query routes as with such a router; it has the trip transfers of the realtime trips and the stop times of the days
  it changes, which it caches, and shares the rest with the router, which all services of a timetable share. On the
  Swiss feed, a layer of about 14 000 realtime trips is built in about 0.5 s; with reading the feed and the stop times
  of the days the queries take, an update takes about 0.8 s, the first one about 2 s. The service then holds about
  185 MB more heap than without realtime data, and about 75 MB more than one whose router is built anew with the update,
  as `benchmark/bench.sh load` measures the heap after the updates. Only an update with new information builds a layer:
  one that is not newer than the update of the service leaves the service as it is, and one that runs the trips as the
  one before, differing only in the trips it expects as scheduled or in the stops it has data for, keeps the layer.

## Options

### Query

`ConnectionQueryConfig` of the service, mapped to `QueryConfig` of the router; the REST parameters of `/routing`. An
option has the same name in each, with `maximum` and `minimum` spelled out in Java, except the flag `realtime` of the
router for `realtimeMode`, and so has the feature that tells whether the service supports it:
`supportsMaximumWalkDuration()` of `RoutingFeatures` is `supportsMaxWalkDuration` of `GET /routing`.

| Service                   | Router                    | REST                   | Meaning                                                                                                                                                       |
|---------------------------|---------------------------|------------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `timeWindowDuration`      | the range queries         | `timeWindowDuration`   | Time window in seconds; 0 for none. The application refuses one longer than `naviqore.routing.time-window-duration-maximum`.                                  |
| `maximumWalkDuration`     | `maximumWalkDuration`     | `maxWalkDuration`      | Longest walk in seconds, between stops and to and from a location.                                                                                            |
| `minimumTransferDuration` | `minimumTransferDuration` | `minTransferDuration`  | Shortest transfer in seconds: a change at a stop takes at least this long, a walk between stops this much longer, e.g. to change platforms at ease.           |
| `maximumTransfers`        | `maximumTransfers`        | `maxTransfers`         | Most transfers, so most rides less one.                                                                                                                       |
| `maximumTravelDuration`   | –                         | `maxTravelDuration`    | Longest travel time in seconds, of whole connections; how the service applies it depends on the query and its time window, see [the service](#the-service).   |
| `wheelchairAccessible`    | `wheelchairAccessible`    | `wheelchairAccessible` | Only trips accessible by wheelchair.                                                                                                                          |
| `bikeAllowed`             | `bikeAllowed`             | `bikeAllowed`          | Only trips that take bikes.                                                                                                                                   |
| `travelModes`             | `travelModes`             | `travelModes`          | Only trips of these travel modes, by their ids; all if none, see [travel modes](#travel-modes). The router takes a bit mask.                                  |
| `realtimeMode`            | `realtime`                | `realtimeMode`         | `REALTIME` to route with the realtime update, the default, or `SCHEDULED` as scheduled, see [realtime](#realtime).                                            |
| –                         | `maximumTravelDuration`   | –                      | Latest arrival (earliest departure) after (before) the earliest (latest) source time of a pass, waiting included; the service sets it for range queries only. |
| –                         | `allowSourceTransfer`     | –                      | Whether to walk from the source stops; the service allows it for a stop, not for a location, whose walks it has already made.                                 |
| –                         | `allowTargetTransfer`     | –                      | Whether to walk to the target stops; likewise.                                                                                                                |

### Router and service

The application, the service and the router have the same defaults; a setting of the service starting with `raptor`
is passed to the router.

| Property                                                   | Service (`ServiceConfig`)               | Router (`RaptorConfig`)           | Default             | Meaning                                                                                                      |
|------------------------------------------------------------|-----------------------------------------|-----------------------------------|---------------------|--------------------------------------------------------------------------------------------------------------|
| `naviqore.service.transfer.duration.between-stops-minimum` | `transferDurationBetweenStopsMinimum`   | –                                 | 180                 | Shortest generated walk between stops, in seconds; negative for none.                                        |
| `naviqore.service.transfer.duration.access-egress`         | `transferDurationAccessEgress`          | –                                 | 15                  | Time to get on and off a vehicle, added to walks, in seconds.                                                |
| `naviqore.service.walk.search-radius`                      | `walkSearchRadius`                      | –                                 | 500                 | Radius in meters for stops near a location and for generated walks between stops.                            |
| `naviqore.service.walk.calculator-type`                    | `walkCalculatorType`                    | –                                 | `BEE_LINE_DISTANCE` | How walking durations are calculated.                                                                        |
| `naviqore.service.walk.speed`                              | `walkSpeed`                             | –                                 | 1.4                 | Walking speed in meters per second.                                                                          |
| `naviqore.service.walk.duration-minimum`                   | `walkDurationMinimum`                   | –                                 | 60                  | Longest walk to or from a location that is no leg of its own, in seconds, without the access or egress time. |
| `naviqore.service.optimize-travel-time`                    | `optimizeTravelTime`                    | –                                 | `true`              | Optimize the travel time of connections without a time window, see above.                                    |
| `naviqore.raptor.days-to-scan`                             | `raptorDaysToScan`                      | `daysToScan`                      | 3                   | Service days around the date of a query that are scanned for trips, and those its window reaches.            |
| `naviqore.raptor.same-stop-transfer-duration-default`      | `raptorSameStopTransferDurationDefault` | `sameStopTransferDurationDefault` | 120                 | Same stop transfer time where the timetable gives none, in seconds.                                          |
| `naviqore.raptor.stop-time-cache-size`                     | `raptorStopTimeCacheSize`               | `stopTimeCacheSize`               | 30                  | Service days whose stop times are cached.                                                                    |
| `naviqore.raptor.stop-time-cache-strategy`                 | `raptorStopTimeCacheStrategy`           | `stopTimeCacheStrategy`           | `LRU`               | Which service day a full cache evicts: `LRU` or `MRU`.                                                       |
| `naviqore.gtfs.realtime.uri`                               | `realtimeRepository`                    | –                                 | none                | GTFS Realtime feed of the trip updates the service answers with, see [realtime](#realtime).                  |
| `naviqore.routing.time-window-duration-maximum`            | –                                       | –                                 | 86 400, a day       | Longest time window of a request to the application, in seconds; a longer one is refused.                    |

## Decisions

- **The router routes from stop to stop.** The first and last mile depend on locations, walking and access times,
  which the service knows; the router gets their result as times at the source stops and walks from the target stops.
  That keeps the router's interface and tests free of locations.
- **A range query is a range query.** It answers a time window, as in the paper. The service no longer runs a range
  query to optimize connections without a window: a query in the other direction does that exactly, for as long a
  connection as there is, and its cost does not grow with a range.
- **Time windows of connections and isolines differ** in what they compare with: connections with every connection,
  isolines with the connections leaving in the window, see above.
- **Transfer rules apply to the trips they name, exactly.** A rule for particular trips could be folded into the
  transfer time of its stop, the longest of the trips or the shortest, but either is wrong for some connection: the
  longest misses connections the stop allows, the shortest finds ones the rule refuses. Slots and boarding by rule
  apply each rule to its trips, at a cost only at the stops and routes that have rules, and slots only where a rule
  is restrictive.
- **Staying on board is a ride.** The vehicle continues as another trip, so it counts as a transfer, also towards the
  maximum transfers of a query, but takes no time. A connection shows it as the next ride, with no walk before it, also
  between two stops.
- **The same timetable gives the same answers, on every start.** Of equally good alternatives, RAPTOR keeps the one it
  meets first. The order it meets them in is set when the router is built, never by the order of its input or of a
  map, which can change from one JVM start to the next: stops are numbered by id, routes ordered by their first
  departure and then by id, trips with the same times by id, and the stops of a query by their number.
