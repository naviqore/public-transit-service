# Agent Instructions

Guidelines for AI coding agents (and humans) working on this repository. See [CONTRIBUTING.md](CONTRIBUTING.md) for
the contribution process and commit conventions.

## Project

Java 25, multi-module Maven build (use the wrapper `./mvnw`):

- `libs/utils`, `libs/timetable`, `libs/gtfs`, `libs/gtfs-sample`, `libs/raptor`, `libs/public-transit-service`: the
  libraries, from shared utilities to the routing service.
- `app`: the Spring Boot REST application.
- `benchmark`: benchmarks of the routing service.

## Before Finishing a Task

1. Run `./mvnw clean verify`. It must pass: the compiler runs with `-Xlint:all`, Error Prone and NullAway, and fails
   on any warning, including deprecations.
2. If the SonarQube MCP server or SonarQube for IDE is available, analyze the changed files and fix the reported issues.
   SonarQube Cloud analyzes every pull request in CI.

Fix the cause of a warning rather than suppressing it. Suppress only deliberate cases, as narrowly as possible, and
comment why.

## Commits and Pull Requests

Commit messages and pull request descriptions carry no attribution lines: no `Co-Authored-By` trailer and no
"Generated with" footer, even where an agent's own instructions add them by default.

## Code Conventions

- Follow the IntelliJ code style in `.idea/codeStyles` (lines up to 120 characters) and keep the shared inspection
  profile in `.idea/inspectionProfiles` free of warnings.
- Lombok is used for boilerplate, e.g. getters, constructors and builders.
- Null safety: every main package is `@NullMarked` (JSpecify) in its `package-info.java`, so types are non-null unless
  annotated `@Nullable`. Add a `package-info.java` to new main packages. For arrays, `@Nullable X[]` means nullable
  elements, `X @Nullable []` a nullable array.
- Use `Objects.requireNonNull` for lookups whose keys are known to be present, and `assert` for internal invariants.
- Records may hold arrays. Builder methods may return values callers ignore, and classes need not be records.
- Comments explain why, not what, and stay short.

## Configuration

- The properties of the application are under `naviqore`, in kebab case, grouped by the component that applies them:
  `gtfs`, `routing` and `home-page` by the application, `service` by the public transit service, `raptor` by its
  router. A setting of `ServiceConfig` or `RaptorConfig` is named after its property, segment for segment, so a
  qualifier such as `minimum` or `default` comes last: `walkDurationMinimum` for
  `naviqore.service.walk.duration-minimum`.
- `app/src/main/resources/application.properties` lists every property with a plain value, its default, the same as in
  the libraries for the service and the router (`DEFAULT_*` in `ServiceConfig` and `RaptorConfig`); only
  `naviqore.gtfs.static.uri` has none and is set to a sample feed for development. `NaviqorePropertiesTest` checks
  this.
- Each property is set by the environment variable named after it in upper case, with `.` and `-` replaced by `_`, as
  Spring binds it: `naviqore.gtfs.static.uri` by `NAVIQORE_GTFS_STATIC_URI`, `logging.level.root` by
  `LOGGING_LEVEL_ROOT`. An environment variable takes precedence over the file, so the file needs no placeholders.
- A new or changed property is changed in `application.properties`, `NaviqoreProperties`, the libraries' defaults,
  and the tables of `docs/routing.md` and `docs/upgrade.md`.

## Tests

- JUnit 5. Unit tests run with Surefire; integration tests are named `*IT` and run with Failsafe.
- Add tests for changed behavior, and keep them focused.
