# Public Transit Service

Public transit schedule information and connection routing service based on GTFS data and the RAPTOR algorithm.

## Features

- **GTFS Integration:** Integrates public transit schedules using the General Transit Feed Specification (GTFS)
  format [1].
- **Efficient Routing:** Utilizes the RAPTOR (Round-based Public Transit Routing) algorithm for optimized transit
  routes [2].
- **RESTful API:** Provides an API for querying transit schedule information and connections.
- **GTFS Realtime:** Optionally routes with the trip updates of a GTFS Realtime feed and answers with the expected times
  beside the planned ones, see [docs/routing.md](docs/routing.md#realtime).

How connections and isolines are routed, with and without a time window, and the options of the router and the service:
[docs/routing.md](docs/routing.md). What changes when upgrading from 4.x or 5.0: [docs/upgrade.md](docs/upgrade.md).

## Installation

This project is structured as a Maven multi-module project under `org.naviqore`:

- **naviqore-app**: Spring REST application that exposes the public transit service library through HTTP endpoints.
- **naviqore-libs**: Parent POM for Naviqore public transit libraries.
    - **naviqore-public-transit-service**: Public transit schedule queries and connection routing service.
    - **naviqore-raptor**: Implementation of the RAPTOR algorithm.
    - **naviqore-timetable**: Format-neutral timetable model, which the service is built from.
    - **naviqore-gtfs**: Implementation of the General Transit Feed Specification.
    - **naviqore-gtfs-sample**: Access to GTFS sample datasets for testing purposes.
    - **naviqore-utils**: Common utility classes shared across the Naviqore libraries.
- **naviqore-benchmark**: Benchmarking the performance of the Naviqore libraries, see [its README](benchmark/README.md).

### Build Locally

Follow the steps below to build and run the project locally. The build needs JDK 25; Maven comes with the wrapper:

1. Clone the repository:
   ```bash
   git clone https://github.com/naviqore/public-transit-service.git
   cd public-transit-service
   ```

2. Build the project using Maven:

   ```bash
   ./mvnw clean install
   ```

3. Run the application module:

   ```bash
   export NAVIQORE_GTFS_STATIC_URI=<URL or PATH>
   ./mvnw spring-boot:run -pl app
   ```

### Maven Central

The project's library modules are available in
the [Maven Central Repository](https://central.sonatype.com/namespace/org.naviqore) and can be added to Maven projects
as needed. For example, to use the public transit service on a GTFS feed, include the following dependencies:

```xml

<dependencies>
    <dependency>
        <groupId>org.naviqore</groupId>
        <artifactId>naviqore-public-transit-service</artifactId>
        <version>x.x.x</version> <!-- replace with latest version -->
    </dependency>
    <dependency>
        <groupId>org.naviqore</groupId>
        <artifactId>naviqore-gtfs</artifactId>
        <version>x.x.x</version> <!-- replace with latest version -->
    </dependency>
</dependencies>
```

The service is built from a timetable: a GTFS schedule is one, and any other schedule source can be used by
implementing the interfaces of `naviqore-timetable`.

A simple working example of how to use the public transit service in your Java application:

```java
public class PublicTransitServiceExample {
    public static final String GTFS_STATIC_URI = "https://github.com/google/transit/raw/refs/heads/master/gtfs/spec/en/examples/sample-feed-1.zip";
    public static final String ORIG_STOP_ID = "STAGECOACH";
    public static final GeoCoordinate DEST_LOCATION = new GeoCoordinate(36.9149, -116.7614);
    public static final OffsetDateTime DEPARTURE_TIME = LocalDateTime.of(2007, 1, 1, 0, 0)
            .atZone(ZoneId.of("America/Los_Angeles"))
            .toOffsetDateTime();

    static void main() throws IOException, InterruptedException, StopNotFoundException, ConnectionRoutingException {

        TimetableRepository repo = () -> {
            new FileDownloader(GTFS_STATIC_URI).downloadTo(Path.of("."), "gtfs.zip", true);
            return new GtfsScheduleReader().read("gtfs.zip");
        };

        ServiceConfig serviceConfig = ServiceConfig.builder().timetableRepository(repo).build();
        PublicTransitService service = new PublicTransitServiceFactory(serviceConfig).create();

        Stop orig = service.getStopById(ORIG_STOP_ID);
        ConnectionQueryConfig queryConfig = ConnectionQueryConfig.defaults();
        List<Connection> connections = service.getConnections(orig, DEST_LOCATION, DEPARTURE_TIME, TimeType.DEPARTURE,
                queryConfig);
    }
}
```

## Deployment

To deploy `public-transit-service` using Docker, run the following command:

```bash
docker run -p 8080:8080 -e NAVIQORE_GTFS_STATIC_URI=<URL or PATH> ghcr.io/naviqore/public-transit-service:latest
```

For more configuration options, refer to the [application.properties](app/src/main/resources/application.properties)
file. Each property is set by the environment variable of its name in upper case, with `.` and `-` replaced by `_`, such
as `NAVIQORE_GTFS_STATIC_URI` for `naviqore.gtfs.static.uri`. Version 5.0 moved the properties under `naviqore` and
renamed their environment variables, see [docs/upgrade.md](docs/upgrade.md).

Access the service at http://localhost:8080 to explore schedules and query transit connections.

## Contributing

We welcome contributions! See our [Contribution Guidelines](CONTRIBUTING.md) for how to submit bug reports, feature
requests, and pull requests.

## License

This project is licensed under the MIT license. See the [LICENSE](LICENSE) file for details.

## References

[1] General Transit Feed Specification. (n.d.). Retrieved May 25, 2024, from [https://gtfs.org/](https://gtfs.org/)

[2] Delling, D., Pajor, T., & Werneck, R. F. (2012). Round-Based Public Transit Routing. In *2012 Proceedings of the
Meeting on Algorithm Engineering and Experiments (ALENEX)* (pp. 130-140).
SIAM. [https://doi.org/10.1137/1.9781611972924.13](https://epubs.siam.org/doi/abs/10.1137/1.9781611972924.13)
