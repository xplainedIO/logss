-- Runs on every startup, so every statement must be idempotent.
-- Timestamps are Unix nanoseconds (as sent in OTLP); durations are milliseconds.

-- One row per request or background job.
CREATE TABLE IF NOT EXISTS traces (
    trace_id     TEXT    PRIMARY KEY NOT NULL,   -- hex
    service      TEXT,                           -- resource service.name
    instance_id  TEXT,                           -- resource service.instance.id, changes on restart
    name         TEXT,                           -- root span name, e.g. GET /api/orders or Worker.run
    method       TEXT,                           -- http.request.method of the root
    route        TEXT,                           -- http.route of the root, e.g. /api/orders/{id}
    status_code  INTEGER,                        -- http.response.status_code of the root
    start_ns     INTEGER NOT NULL,               -- earliest span start
    duration_ms  REAL,                           -- root span duration; NULL until the root arrives
    span_count   INTEGER NOT NULL DEFAULT 0,
    db_count     INTEGER NOT NULL DEFAULT 0,     -- spans with category 'db'
    error_count  INTEGER NOT NULL DEFAULT 0,     -- spans with status 'error'
    has_root     INTEGER NOT NULL DEFAULT 0      -- 1 once the root span has arrived
);
CREATE INDEX IF NOT EXISTS idx_traces_start ON traces (start_ns DESC);
CREATE INDEX IF NOT EXISTS idx_traces_route ON traces (method, route, start_ns DESC);

-- The steps inside a trace.
CREATE TABLE IF NOT EXISTS spans (
    trace_id       TEXT    NOT NULL,
    span_id        TEXT    NOT NULL,
    parent_span_id TEXT,                         -- NULL for the root
    name           TEXT    NOT NULL,
    category       TEXT    NOT NULL DEFAULT 'other'
                   CHECK (category IN ('http_server', 'http_client', 'db', 'messaging', 'code', 'other')),
    depth          INTEGER NOT NULL DEFAULT 0,   -- 0 for the root (or a span whose parent has not arrived)
    start_ns       INTEGER NOT NULL,
    duration_ms    REAL    NOT NULL,
    status         TEXT    NOT NULL DEFAULT 'unset'
                   CHECK (status IN ('unset', 'ok', 'error')),
    code_function  TEXT,                         -- e.g. OrderRepository.findAll
    -- Database
    db_operation   TEXT,                         -- db.operation.name / db.operation
    db_table       TEXT,                         -- db.collection.name / db.sql.table
    sql            TEXT,                         -- db.query.text / db.statement
    -- HTTP (incoming for http_server, outgoing for http_client)
    http_method    TEXT,
    http_url       TEXT,                         -- url.full for outgoing calls, url.path for incoming
    http_status    INTEGER,
    PRIMARY KEY (trace_id, span_id)
);
CREATE INDEX IF NOT EXISTS idx_spans_parent ON spans (trace_id, parent_span_id);

-- N+1 queries found in a request: one row per statement that repeated (see NPlusOneDetector).
-- Worked out again whenever more spans of the request arrive.
CREATE TABLE IF NOT EXISTS n_plus_one (
    trace_id      TEXT    NOT NULL,
    shape_hash    TEXT    NOT NULL,                -- the statement with its values taken out; the same in every request
    kind          TEXT    NOT NULL
                  CHECK (kind IN ('lazy_load', 'repository_loop', 'select_before_save', 'write_loop')),
    db_operation  TEXT    NOT NULL,                -- SELECT, INSERT, UPDATE, DELETE
    db_table      TEXT,
    title         TEXT    NOT NULL,                -- e.g. N+1 query on order_item (12×)
    sql           TEXT,                            -- the first of the repeated statements
    count         INTEGER NOT NULL,
    total_ms      REAL    NOT NULL,                -- time spent in all of them together
    loop_span_id  TEXT,                            -- the span they all run under: where the loop is
    location      TEXT,                            -- call path down to that span
    caller        TEXT,                            -- the call each query went through; NULL for lazy loads
    suggestion    TEXT    NOT NULL,
    span_ids      TEXT    NOT NULL,                -- the repeated spans, comma separated
    PRIMARY KEY (trace_id, shape_hash)
);
CREATE INDEX IF NOT EXISTS idx_n_plus_one_shape ON n_plus_one (shape_hash);

-- Request and response bodies of incoming HTTP requests, recorded by the logss agent extension
-- (agent-extension/). One row per server span that had any; kept apart from spans so most spans stay small.
CREATE TABLE IF NOT EXISTS http_bodies (
    trace_id              TEXT    NOT NULL,
    span_id               TEXT    NOT NULL,
    request_body          TEXT,                    -- text bodies only, cut at the extension's limit (8 KB)
    request_content_type  TEXT,
    request_size          INTEGER,                 -- bytes the app read in total
    request_truncated     INTEGER NOT NULL DEFAULT 0,
    response_body         TEXT,
    response_content_type TEXT,
    response_size         INTEGER,
    response_truncated    INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (trace_id, span_id)
);
