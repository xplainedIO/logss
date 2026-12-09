package com.logss.main.traces;

import com.google.protobuf.InvalidProtocolBufferException;
import com.logss.main.analysis.NPlusOneDetector;
import com.logss.main.analysis.NPlusOneDetector.NPlusOne;
import com.logss.main.analysis.NPlusOneDetector.TraceSpan;
import com.logss.main.traces.helpers.Attributes;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.trace.v1.ResourceSpans;
import io.opentelemetry.proto.trace.v1.ScopeSpans;
import io.opentelemetry.proto.trace.v1.Span;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.OptionalDataException;
import java.util.*;

@Service
public class TraceService {
    private final TracePrinter tracePrinter;


    // A retry sends the same span again; it is identical, so keep the first copy.
    private static final String SPAN_INSERT = """
            INSERT INTO spans (trace_id, span_id, parent_span_id, name, category, start_ns, duration_ms, status,
                               code_function, db_operation, db_table, sql, http_method, http_url, http_status)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (trace_id, span_id) DO NOTHING
            """;

    // Each batch may know an earlier start.
    private static final String TRACE_UPSERT = """
            INSERT INTO traces (trace_id, service, instance_id, start_ns)
            VALUES (?, ?, ?, ?)
            ON CONFLICT (trace_id) DO UPDATE SET
                start_ns    = MIN(traces.start_ns, excluded.start_ns),
                service     = COALESCE(traces.service, excluded.service),
                instance_id = COALESCE(traces.instance_id, excluded.instance_id)
            """;

    // Only the batch with the root knows what the request was and how long it took.
    private static final String TRACE_ROOT = """
            UPDATE traces
            SET name = ?, method = ?, route = ?, status_code = ?, duration_ms = ?, has_root = 1
            WHERE trace_id = ?
            """;

    // Counts over everything stored so far, so they stay right whichever batch arrives last.
    private static final String TRACE_COUNTS = """
            UPDATE traces SET
                span_count  = (SELECT count(*) FROM spans WHERE trace_id = traces.trace_id),
                db_count    = (SELECT count(*) FROM spans WHERE trace_id = traces.trace_id AND category = 'db'),
                error_count = (SELECT count(*) FROM spans WHERE trace_id = traces.trace_id AND status = 'error')
            WHERE trace_id = ?
            """;

    // Depth from the top of the tree. A span whose parent has not arrived yet counts as a top-level span
    // until a later batch brings the parent, when this runs again.
    private static final String SPAN_DEPTHS = """
            WITH RECURSIVE tree (span_id, depth) AS (
                SELECT span_id, 0
                FROM spans s
                WHERE trace_id = ?1
                  AND (parent_span_id IS NULL
                       OR NOT EXISTS (SELECT 1 FROM spans p WHERE p.trace_id = ?1 AND p.span_id = s.parent_span_id))
                UNION ALL
                SELECT c.span_id, tree.depth + 1
                FROM spans c JOIN tree ON c.parent_span_id = tree.span_id
                WHERE c.trace_id = ?1 AND tree.depth < 200
            )
            UPDATE spans
            SET depth = (SELECT depth FROM tree WHERE tree.span_id = spans.span_id)
            WHERE trace_id = ?1 AND span_id IN (SELECT span_id FROM tree)
            """;

    // Only spans the agent extension put bodies on; a retry sends the same ones again.
    private static final String BODY_INSERT = """
            INSERT INTO http_bodies (trace_id, span_id, request_body, request_content_type, request_size,
                                     request_truncated, response_body, response_content_type, response_size,
                                     response_truncated)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (trace_id, span_id) DO NOTHING
            """;

    private static final String TRACE_SPANS = """
            SELECT span_id, parent_span_id, name, category, start_ns, duration_ms, code_function,
                   db_operation, db_table, sql
            FROM spans
            WHERE trace_id = ?
            """;

    private static final String N_PLUS_ONE_INSERT = """
            INSERT INTO n_plus_one (trace_id, shape_hash, kind, db_operation, db_table, title, sql, count, total_ms,
                                    loop_span_id, location, caller, suggestion, span_ids)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbc;
    private final NPlusOneDetector nPlusOneDetector;

    public TraceService(TracePrinter tracePrinter, JdbcTemplate jdbc, NPlusOneDetector nPlusOneDetector) {
        this.tracePrinter = tracePrinter;
        this.jdbc = jdbc;
        this.nPlusOneDetector = nPlusOneDetector;
    }

    public ResponseEntity<byte[]> exportTraces(byte[] body, String encoding) {

        ExportTraceServiceRequest request;

        try {
            request = ExportTraceServiceRequest.parseFrom(body);
        } catch (InvalidProtocolBufferException e) {
            // 400 tells the agent the payload is bad, so it does not retry it
            return ResponseEntity.badRequest().build();
        }

        List<SpanInfo> spans = new ArrayList<>();

        for (ResourceSpans resourceSpans : request.getResourceSpansList()) {

            Map<String, Object> resource = Attributes.toMap(resourceSpans.getResource().getAttributesList());
            String service = Attributes.str(resource, "service.name");
            String instanceId = Attributes.str(resource, "service.instance.id");

            for (ScopeSpans scopeSpans : resourceSpans.getScopeSpansList()) {
                for (Span span : scopeSpans.getSpansList()) {
                    spans.add(SpanInfo.from(span, service, instanceId));
                }
            }
        }

        save(spans);

        /**
         * DEBUG: uncomment to print each finished request to the console as a call tree, with its SQL, bodies and
         * N+1 queries (see TracePrinter for an example of the output). Handy when working on analysis or the
         * schema without opening the UI. Leave it commented out in commits: it logs SQL values and bodies.
         */
        // spans.stream()
        //     .filter(span -> span.parentSpanId() == null)
        //     .map(SpanInfo::traceId)
        //     .distinct()
        //     .forEach(tracePrinter::print);

        return ResponseEntity.ok().build();
    }

    @Transactional
    public void save(List<SpanInfo> spans) {

        Map<String, List<SpanInfo>> spansInATrace = new LinkedHashMap<>();

        spans.forEach(span -> spansInATrace.computeIfAbsent(span.traceId(), key -> new ArrayList<>()).add(span));

        spansInATrace.forEach((traceId, traceSpans) -> {
            SpanInfo first = traceSpans.getFirst();

            long startNs = traceSpans.stream().mapToLong(SpanInfo::startNs).min().getAsLong();

            jdbc.update(TRACE_UPSERT, traceId, first.service(), first.instanceId(), startNs);
        });

        List<Object[]> rows = new ArrayList<>();

        for (SpanInfo span : spans) {
            rows.add(new Object[]{
                    span.traceId(),
                    span.spanId(),
                    span.parentSpanId(),
                    span.name(),
                    span.category(),
                    span.startNs(),
                    span.durationMs(),
                    span.status(),
                    span.codeFunction(),
                    span.dbOperation(),
                    span.dbTable(),
                    span.sql(),
                    span.httpMethod(),
                    span.httpUrl(),
                    span.httpStatus()
            });
        }

        jdbc.batchUpdate(SPAN_INSERT, rows);

        List<Object[]> bodies = new ArrayList<>();
        for (SpanInfo span : spans) {
            HttpBodies body = span.bodies();
            if (body == null) continue;
            bodies.add(new Object[]{
                    span.traceId(),
                    span.spanId(),
                    body.requestBody(),
                    body.requestContentType(),
                    body.requestSize(),
                    body.requestTruncated() ? 1 : 0,
                    body.responseBody(),
                    body.responseContentType(),
                    body.responseSize(),
                    body.responseTruncated() ? 1 : 0
            });
        }
        jdbc.batchUpdate(BODY_INSERT, bodies);

        spansInATrace.forEach((traceId, traceSpans) -> {
            traceSpans.stream().filter(SpanInfo::isRoot).findFirst().ifPresent(root ->
                    jdbc.update(TRACE_ROOT, root.name(), root.httpMethod(), root.route(), root.httpStatus(),
                            root.durationMs(), traceId));

            jdbc.update(TRACE_COUNTS, traceId);
            jdbc.update(SPAN_DEPTHS, traceId);
            findNPlusOne(traceId);
        });
    }

    private void findNPlusOne(String traceId) {
        List<TraceSpan> spans = jdbc.query(TRACE_SPANS, (rs, i) -> new TraceSpan(
                rs.getString("span_id"),
                rs.getString("parent_span_id"),
                rs.getString("name"),
                rs.getString("category"),
                rs.getLong("start_ns"),
                rs.getDouble("duration_ms"),
                rs.getString("code_function"),
                rs.getString("db_operation"),
                rs.getString("db_table"),
                rs.getString("sql")), traceId);

        List<Object[]> rows = new ArrayList<>();
        for (NPlusOne found : nPlusOneDetector.detect(spans)) {
            rows.add(new Object[]{
                    traceId,
                    found.shapeHash(),
                    found.kind(),
                    found.operation(),
                    found.table(),
                    found.title(),
                    found.sql(),
                    found.count(),
                    found.totalMs(),
                    found.loopSpanId(),
                    found.location(),
                    found.caller(),
                    found.suggestion(),
                    String.join(",", found.spanIds())
            });
        }

        jdbc.update("DELETE FROM n_plus_one WHERE trace_id = ?", traceId);
        jdbc.batchUpdate(N_PLUS_ONE_INSERT, rows);
    }
}
