# logss

**See what your backend actually did, on your own machine.** logss receives OpenTelemetry traces from your
local app and shows each request with the SQL it ran (with real values) and the N+1 queries in it, each with a
suggested fix.

It runs locally as one jar, stores everything in a SQLite file, and needs no account or cloud service.

## What it shows

- **Requests.** Every HTTP request your app handled, newest first, filterable by method.
- **The call tree.** Each request's spans: controller, repository calls and SQL, in the order they ran.
- **SQL with values.** `where id=1152` instead of `where id=?` (with the recommended agent setting below).
- **N+1 queries.** The same statement repeated in one request, grouped and explained:

  | Kind | What it means | Suggested fix |
  | --- | --- | --- |
  | `lazy_load` | A lazy relation is read item by item in a loop | `JOIN FETCH`, `@EntityGraph` or a batch fetch size |
  | `repository_loop` | The code calls a repository method inside a loop | Load the rows in one query, e.g. `findAllById` |
  | `select_before_save` | `save()` on an entity with a preset ID runs `merge()`, which loads the row first | Implement `Persistable.isNew()` (or add a `@Version` field) and use `saveAll` |
  | `write_loop` | INSERT, UPDATE or DELETE one row at a time | Turn on JDBC batching and use `saveAll`, or one bulk query |

- **Routes.** A summary per endpoint, and a list of all N+1 queries found across requests.

The UI follows your system's light or dark theme.

## Quick start

You need Java 21 or newer.

**1. Build and start logss** (from this repository):

```bash
./mvnw package
java -jar target/logss.jar
```

The build downloads its own Node.js to build the UI, so Java is all you need. logss listens on
http://localhost:4318: that address both receives traces and serves the UI.

**2. Start your app with the OpenTelemetry Java agent**, pointed at logss. Download
[`opentelemetry-javaagent.jar`](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases)
(tested with 2.32.0), then:

```bash
java -javaagent:/path/to/opentelemetry-javaagent.jar -Dotel.service.name=my-app -Dotel.exporter.otlp.endpoint=http://localhost:4318 -Dotel.exporter.otlp.protocol=http/protobuf -Dotel.metrics.exporter=none -Dotel.logs.exporter=none -Dotel.instrumentation.jdbc.experimental.capture-query-parameters=true -Dotel.instrumentation.common.experimental.controller-telemetry.enabled=true -jar your-app.jar
```

The last two flags are optional but recommended: the first shows the value bound to each `?` in SQL, the second
adds a span per controller method so N+1 queries name the method that caused them. All `-D` flags go before
`-jar`.

**3. Call your app**, then open http://localhost:4318.

## Configuration

| Property | Default | Meaning |
| --- | --- | --- |
| `logss.n-plus-one.min-repeats` | `5` | How many times one statement must repeat in a request to count as an N+1 query |
| `server.port` | `4318` | The port for traces and the UI. If you change it, change `-Dotel.exporter.otlp.endpoint` too |

Pass them as `--name=value` after `-jar target/logss.jar`.

## Privacy and security

- logss listens on `127.0.0.1` only and has no login. Do not expose it to a network.
- Everything stays on your machine, in `logss.db` in the directory you start it from. That file contains SQL
  values, so treat it like a database dump. Delete the file (with logss stopped) to clear everything.
- Nothing is deleted automatically yet, so the file grows while you use it.

## How it works

1. The agent sends spans to `POST /v1/traces` (OTLP over HTTP, protobuf).
2. logss stores them in SQLite. The spans of one request arrive in several batches; each batch updates the
   request and re-runs N+1 detection on it.
3. Detection groups identical SQL (literals replaced by `?`), finds statements that repeat, and works out what
   kind of loop caused them from the spans around them.
4. The UI (React) polls a small JSON API under `/api` every few seconds.

## Limits

- Tested with the OpenTelemetry Java agent 2.32.0 and Spring Boot 3. Other languages should work if they send
  OTLP over HTTP with protobuf, but are untested.
- One app at a time. Traces that cross several services are not shown as one request.
- OTLP over gRPC and JSON are not supported.

## Development

```
logss/
├── src/main/java/com/logss/main/
│   ├── traces/      OTLP receiver and storage
│   ├── analysis/    N+1 detection
│   └── api/         the JSON API for the UI
├── src/main/resources/schema.sql
└── frontend/        the React UI (Vite); built into the jar by Maven
```

```bash
./mvnw verify                                        # build and run the tests
./mvnw package -Dskip.installnodenpm -Dskip.npm      # Java only, skip the UI build
cd frontend && npm install && npm run dev            # UI with hot reload
```

## License

[MIT](LICENSE)
