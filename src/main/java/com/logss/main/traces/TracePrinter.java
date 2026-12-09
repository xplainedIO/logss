package com.logss.main.traces;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

/**
 * Prints one stored request as a call tree, e.g.
 * <pre>
 * trace 4bf92f35a1b2 · shop · 9 spans
 * └─ GET /api/orders  31.0 ms  → 200
 *    « response  [{"id":1,"items":[...]}]
 *    └─ OrderController.list  30.0 ms
 *       ├─ OrderRepository.findAll  3.0 ms
 *       │  └─ SELECT shop.orders  1.0 ms  select o.id from orders o
 *       └─ SELECT shop.order_item  ×6  Σ 6.0 ms  ⚠ N+1  select i.id from order_item i where i.order_id=?
 *
 * ⚠ N+1 query on order_item (6×)  Σ 6.0 ms  in GET /api/orders → OrderController.list
 *   select i.id from order_item i where i.order_id=?
 *   fix: Each item loads its order_item with a separate query: ...
 * </pre>
 * Consecutive siblings with the same name and SQL are folded into one ×N line, so a loop does not fill the console.
 */
@Component
public class TracePrinter {

    private static final Logger log = LoggerFactory.getLogger(TracePrinter.class);
    private static final int MAX_SQL = 120;

    private static final String SPANS = """
            SELECT s.span_id, s.parent_span_id, s.name, s.start_ns, s.duration_ms, s.sql, s.http_status, s.status,
                   b.request_body, b.response_body
            FROM spans s
            LEFT JOIN http_bodies b ON b.trace_id = s.trace_id AND b.span_id = s.span_id
            WHERE s.trace_id = ?
            ORDER BY s.start_ns
            """;

    private static final String SUMMARY = """
            SELECT service, span_count, db_count, error_count
            FROM traces
            WHERE trace_id = ?
            """;

    private static final String N_PLUS_ONE = """
            SELECT title, sql, total_ms, location, suggestion, span_ids
            FROM n_plus_one
            WHERE trace_id = ?
            ORDER BY total_ms DESC, count DESC
            """;

    private final JdbcTemplate jdbc;

    public TracePrinter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    record Row(String spanId, String parentSpanId, String name, long startNs, double ms,
               String sql, Integer statusCode, String status, String requestBody, String responseBody) {

        boolean error() {
            return "error".equals(status);
        }

        /** Spans with the same key next to each other are folded into one line. */
        String foldKey() {
            return name + "\u0000" + Objects.toString(sql, "");
        }
    }

    public void print(String traceId) {
        log.info("\n{}", render(traceId));
    }

    String render(String traceId) {
        List<Row> spans = jdbc.query(SPANS, TracePrinter::row, traceId);
        List<Map<String, Object>> summary = jdbc.queryForList(SUMMARY, traceId);
        List<Map<String, Object>> nPlusOne = jdbc.queryForList(N_PLUS_ONE, traceId);

        Set<String> repeated = new HashSet<>();
        nPlusOne.forEach(found -> repeated.addAll(List.of(found.get("span_ids").toString().split(","))));

        Set<String> ids = new HashSet<>();
        spans.forEach(span -> ids.add(span.spanId()));

        // A span whose parent never arrived is shown at the top level rather than dropped.
        List<Row> roots = new ArrayList<>();
        Map<String, List<Row>> children = new HashMap<>();
        for (Row span : spans) {
            if (span.parentSpanId() == null || !ids.contains(span.parentSpanId())) {
                roots.add(span);
            } else {
                children.computeIfAbsent(span.parentSpanId(), key -> new ArrayList<>()).add(span);
            }
        }

        StringBuilder out = new StringBuilder()
                .append("trace ").append(traceId, 0, Math.min(12, traceId.length()));
        if (!summary.isEmpty()) {
            Map<String, Object> trace = summary.getFirst();
            out.append(" · ").append(Objects.toString(trace.get("service"), "unknown service"))
                    .append(" · ").append(trace.get("span_count")).append(" spans")
                    .append(" · ").append(trace.get("db_count")).append(" queries")
                    .append(" · ").append(trace.get("error_count")).append(" errors");
        }
        if (!nPlusOne.isEmpty()) {
            out.append(" · ").append(nPlusOne.size()).append(" N+1");
        }
        out.append('\n');

        renderSiblings(roots, "", children, repeated, out);

        for (Map<String, Object> found : nPlusOne) {
            out.append('\n').append("⚠ ").append(found.get("title"))
                    .append(String.format("  Σ %.1f ms", ((Number) found.get("total_ms")).doubleValue()));
            if (found.get("location") != null) {
                out.append("  in ").append(found.get("location"));
            }
            out.append('\n');
            if (found.get("sql") != null) {
                out.append("  ").append(shorten(found.get("sql").toString())).append('\n');
            }
            out.append("  fix: ").append(found.get("suggestion")).append('\n');
        }
        return out.toString();
    }

    private void renderSiblings(List<Row> siblings, String prefix, Map<String, List<Row>> children,
                                Set<String> repeated, StringBuilder out) {
        List<List<Row>> groups = fold(siblings);

        for (int i = 0; i < groups.size(); i++) {
            List<Row> group = groups.get(i);
            Row first = group.getFirst();
            boolean last = i == groups.size() - 1;

            out.append(prefix).append(last ? "└─ " : "├─ ").append(describe(group, repeated)).append('\n');

            // What came in and went out, under the request it belongs to.
            String inner = prefix + (last ? "   " : "│  ");
            if (group.size() == 1 && first.requestBody() != null && !first.requestBody().isBlank()) {
                out.append(inner).append("» request   ").append(shorten(first.requestBody())).append('\n');
            }
            if (group.size() == 1 && first.responseBody() != null && !first.responseBody().isBlank()) {
                out.append(inner).append("« response  ").append(shorten(first.responseBody())).append('\n');
            }

            // For a folded group, the first call's subtree stands for all of them.
            List<Row> below = children.getOrDefault(first.spanId(), List.of());
            renderSiblings(below, prefix + (last ? "   " : "│  "), children, repeated, out);
        }
    }

    private static List<List<Row>> fold(List<Row> siblings) {
        List<List<Row>> groups = new ArrayList<>();
        for (Row span : siblings) {
            if (!groups.isEmpty() && groups.getLast().getFirst().foldKey().equals(span.foldKey())) {
                groups.getLast().add(span);
            } else {
                groups.add(new ArrayList<>(List.of(span)));
            }
        }
        return groups;
    }

    private static String describe(List<Row> group, Set<String> repeated) {
        Row first = group.getFirst();
        StringBuilder line = new StringBuilder(first.name());

        if (group.size() == 1) {
            line.append("  ").append(String.format("%.1f ms", first.ms()));
        } else {
            double total = group.stream().mapToDouble(Row::ms).sum();
            line.append("  ×").append(group.size()).append("  Σ ").append(String.format("%.1f ms", total));
        }

        if (first.statusCode() != null) {
            line.append("  → ").append(first.statusCode());
        }

        long errors = group.stream().filter(Row::error).count();
        if (errors > 0) {
            line.append(group.size() == 1 ? "  ✗ ERROR" : "  ✗ " + errors + " failed");
        }

        if (repeated.contains(first.spanId())) {
            line.append("  ⚠ N+1");
        }

        if (first.sql() != null && !first.sql().isBlank()) {
            line.append("  ").append(shorten(first.sql()));
        }

        return line.toString();
    }

    private static String shorten(String sql) {
        String oneLine = sql.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= MAX_SQL ? oneLine : oneLine.substring(0, MAX_SQL - 1) + "…";
    }

    private static Row row(ResultSet rs, int rowNum) throws SQLException {
        // wasNull() reports on the last column read, so check it straight away.
        int code = rs.getInt("http_status");
        Integer statusCode = rs.wasNull() ? null : code;
        return new Row(
                rs.getString("span_id"),
                rs.getString("parent_span_id"),
                rs.getString("name"),
                rs.getLong("start_ns"),
                rs.getDouble("duration_ms"),
                rs.getString("sql"),
                statusCode,
                rs.getString("status"),
                rs.getString("request_body"),
                rs.getString("response_body"));
    }
}
