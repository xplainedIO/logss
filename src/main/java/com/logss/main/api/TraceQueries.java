package com.logss.main.api;

import com.logss.main.api.TraceViews.HttpBody;
import com.logss.main.api.TraceViews.NPlusOneSummary;
import com.logss.main.api.TraceViews.NPlusOneView;
import com.logss.main.api.TraceViews.RouteSummary;
import com.logss.main.api.TraceViews.SpanNode;
import com.logss.main.api.TraceViews.TraceSummary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;

/** Read-only queries over the traces and spans tables. */
@Repository
class TraceQueries {

    private static final String TRACE_COLUMNS = """
            trace_id, service, instance_id, name, method, route, status_code, start_ns, duration_ms,
            span_count, db_count, error_count, has_root,
            (SELECT count(*) FROM n_plus_one n WHERE n.trace_id = traces.trace_id) AS n_plus_one_count
            """;

    private static final String SPANS = """
            SELECT s.span_id, s.parent_span_id, s.name, s.category, s.depth, s.start_ns, s.duration_ms, s.status,
                   s.code_function, s.db_operation, s.db_table, s.sql, s.http_method, s.http_url, s.http_status,
                   b.request_body, b.request_content_type, b.request_size, b.request_truncated,
                   b.response_body, b.response_content_type, b.response_size, b.response_truncated
            FROM spans s
            LEFT JOIN http_bodies b ON b.trace_id = s.trace_id AND b.span_id = s.span_id
            WHERE s.trace_id = ?
            ORDER BY s.start_ns, s.span_id
            """;

    private static final String ROUTES = """
            SELECT method, route, count(*) AS calls, avg(duration_ms) AS avg_ms, max(duration_ms) AS max_ms,
                   avg(db_count) AS avg_db, sum(error_count) AS errors, max(start_ns) AS last_ns,
                   sum(EXISTS (SELECT 1 FROM n_plus_one n WHERE n.trace_id = traces.trace_id)) AS n_plus_one_calls
            FROM traces
            WHERE route IS NOT NULL
            GROUP BY method, route
            ORDER BY last_ns DESC
            """;

    private static final String N_PLUS_ONE = """
            SELECT shape_hash, kind, db_operation, db_table, title, sql, count, total_ms, loop_span_id, location,
                   caller, suggestion, span_ids
            FROM n_plus_one
            WHERE trace_id = ?
            ORDER BY total_ms DESC, count DESC
            """;

    // Requests without a route (background jobs) are grouped by their name.
    private static final String N_PLUS_ONE_BY_ROUTE = """
            SELECT t.method AS method, COALESCE(t.route, t.name) AS route, n.shape_hash, n.kind, n.db_operation,
                   n.db_table, max(n.sql) AS sql, max(n.suggestion) AS suggestion, count(*) AS requests,
                   avg(n.count) AS avg_count, max(n.count) AS max_count, avg(n.total_ms) AS avg_ms,
                   max(t.start_ns) AS last_ns,
                   (SELECT t2.trace_id FROM n_plus_one n2 JOIN traces t2 ON t2.trace_id = n2.trace_id
                    WHERE n2.shape_hash = n.shape_hash AND t2.method IS t.method
                      AND COALESCE(t2.route, t2.name) IS COALESCE(t.route, t.name)
                    ORDER BY t2.start_ns DESC LIMIT 1) AS latest_trace_id
            FROM n_plus_one n JOIN traces t ON t.trace_id = n.trace_id
            GROUP BY t.method, COALESCE(t.route, t.name), n.shape_hash, n.kind
            ORDER BY last_ns DESC
            """;

    private final JdbcTemplate jdbc;

    TraceQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Newest first. Every filter is optional. */
    List<TraceSummary> list(int limit, Long beforeNs, String service, String method, String route, boolean httpOnly,
                            boolean errorsOnly, boolean nPlusOneOnly) {
        StringBuilder sql = new StringBuilder("SELECT ").append(TRACE_COLUMNS).append(" FROM traces WHERE 1 = 1");
        List<Object> args = new ArrayList<>();

        if (beforeNs != null) {
            sql.append(" AND start_ns < ?");
            args.add(beforeNs);
        }
        if (service != null) {
            sql.append(" AND service = ?");
            args.add(service);
        }
        if (method != null) {
            sql.append(" AND method = ?");
            args.add(method.toUpperCase(Locale.ROOT));
        }
        if (route != null) {
            sql.append(" AND route = ?");
            args.add(route);
        }
        if (httpOnly) {
            // Requests that came in over HTTP: the root is a server span. Background jobs are left out.
            sql.append(" AND EXISTS (SELECT 1 FROM spans s WHERE s.trace_id = traces.trace_id")
                    .append(" AND s.parent_span_id IS NULL AND s.category = 'http_server')");
        }
        if (errorsOnly) {
            sql.append(" AND (error_count > 0 OR status_code >= 500)");
        }
        if (nPlusOneOnly) {
            sql.append(" AND EXISTS (SELECT 1 FROM n_plus_one n WHERE n.trace_id = traces.trace_id)");
        }

        sql.append(" ORDER BY start_ns DESC LIMIT ?");
        args.add(limit);

        return jdbc.query(sql.toString(), TraceQueries::trace, args.toArray());
    }

    /** Matches a full trace id, or a prefix of one when exactly one stored trace starts with it. */
    List<String> resolveId(String idOrPrefix) {
        return jdbc.queryForList("SELECT trace_id FROM traces WHERE trace_id >= ? AND trace_id < ? LIMIT 2",
                String.class, idOrPrefix, idOrPrefix + "￿");
    }

    Optional<TraceSummary> find(String traceId) {
        return jdbc.query("SELECT " + TRACE_COLUMNS + " FROM traces WHERE trace_id = ?", TraceQueries::trace, traceId)
                .stream().findFirst();
    }

    /** The call tree. A span whose parent never arrived is returned at the top level. */
    List<SpanNode> tree(String traceId, long traceStartNs) {
        List<SpanNode> spans = jdbc.query(SPANS, (rs, i) -> span(rs, traceStartNs), traceId);

        Map<String, SpanNode> byId = new HashMap<>();
        spans.forEach(span -> byId.put(span.spanId(), span));

        List<SpanNode> roots = new ArrayList<>();
        for (SpanNode span : spans) {
            SpanNode parent = span.parentSpanId() == null ? null : byId.get(span.parentSpanId());
            if (parent == null) {
                roots.add(span);
            } else {
                parent.children().add(span);
            }
        }
        return roots;
    }

    List<NPlusOneView> nPlusOne(String traceId) {
        return jdbc.query(N_PLUS_ONE, (rs, i) -> new NPlusOneView(
                rs.getString("shape_hash"),
                rs.getString("kind"),
                rs.getString("db_operation"),
                rs.getString("db_table"),
                rs.getString("title"),
                rs.getString("sql"),
                rs.getInt("count"),
                rs.getDouble("total_ms"),
                rs.getString("loop_span_id"),
                rs.getString("location"),
                rs.getString("caller"),
                rs.getString("suggestion"),
                List.of(rs.getString("span_ids").split(","))), traceId);
    }

    /** Every N+1 statement, per route, newest first. */
    List<NPlusOneSummary> nPlusOneByRoute() {
        return jdbc.query(N_PLUS_ONE_BY_ROUTE, (rs, i) -> new NPlusOneSummary(
                rs.getString("method"),
                rs.getString("route"),
                rs.getString("shape_hash"),
                rs.getString("kind"),
                rs.getString("db_operation"),
                rs.getString("db_table"),
                rs.getString("sql"),
                rs.getString("suggestion"),
                rs.getInt("requests"),
                Math.round(rs.getDouble("avg_count") * 10) / 10.0,
                rs.getInt("max_count"),
                Math.round(rs.getDouble("avg_ms") * 100) / 100.0,
                rs.getString("latest_trace_id"),
                instant(rs.getLong("last_ns"))));
    }

    List<RouteSummary> routes() {
        return jdbc.query(ROUTES, (rs, i) -> new RouteSummary(
                rs.getString("method"),
                rs.getString("route"),
                rs.getInt("calls"),
                nullableDouble(rs, "avg_ms"),
                nullableDouble(rs, "max_ms"),
                Math.round(rs.getDouble("avg_db") * 10) / 10.0,
                rs.getInt("errors"),
                rs.getInt("n_plus_one_calls"),
                instant(rs.getLong("last_ns"))));
    }

    private static TraceSummary trace(ResultSet rs, int rowNum) throws SQLException {
        long startNs = rs.getLong("start_ns");
        return new TraceSummary(
                rs.getString("trace_id"),
                rs.getString("service"),
                rs.getString("instance_id"),
                rs.getString("name"),
                rs.getString("method"),
                rs.getString("route"),
                nullableInt(rs, "status_code"),
                startNs,
                instant(startNs),
                nullableDouble(rs, "duration_ms"),
                rs.getInt("span_count"),
                rs.getInt("db_count"),
                rs.getInt("error_count"),
                rs.getInt("n_plus_one_count"),
                rs.getInt("has_root") == 1);
    }

    private static SpanNode span(ResultSet rs, long traceStartNs) throws SQLException {
        return new SpanNode(
                rs.getString("span_id"),
                rs.getString("parent_span_id"),
                rs.getString("name"),
                rs.getString("category"),
                rs.getInt("depth"),
                (rs.getLong("start_ns") - traceStartNs) / 1_000_000.0,
                rs.getDouble("duration_ms"),
                rs.getString("status"),
                rs.getString("code_function"),
                rs.getString("db_operation"),
                rs.getString("db_table"),
                rs.getString("sql"),
                rs.getString("http_method"),
                rs.getString("http_url"),
                nullableInt(rs, "http_status"),
                body(rs, "request"),
                body(rs, "response"),
                null);
    }

    /** Null when the span has no recorded body on that side. */
    private static HttpBody body(ResultSet rs, String side) throws SQLException {
        String body = rs.getString(side + "_body");
        long size = rs.getLong(side + "_size");
        Long sizeOrNull = rs.wasNull() ? null : size;
        if (body == null && sizeOrNull == null) return null;
        return new HttpBody(body, rs.getString(side + "_content_type"), sizeOrNull, rs.getInt(side + "_truncated") == 1);
    }

    private static Instant instant(long epochNs) {
        return Instant.ofEpochSecond(epochNs / 1_000_000_000L, epochNs % 1_000_000_000L);
    }

    // wasNull() reports on the last column read, so it has to be called straight after the read.
    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
        double value = rs.getDouble(column);
        return rs.wasNull() ? null : value;
    }
}
