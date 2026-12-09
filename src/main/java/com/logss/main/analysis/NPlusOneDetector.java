package com.logss.main.analysis;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds N+1 queries in one request: the same SQL statement (values aside) run again and again, usually once per
 * item of a list loaded just before.
 * <p>
 * Each repeated statement becomes one {@link NPlusOne} that says what kind of loop it is and how to fix it:
 * <ul>
 *   <li>{@code lazy_load}: the queries hang straight under the loop, so nothing in the code asked for them;
 *       a lazy relation is being read item by item.</li>
 *   <li>{@code repository_loop}: each query sits under its own call, e.g. OrderRepository.findById, so the code
 *       calls a repository inside a loop.</li>
 *   <li>{@code select_before_save}: the same, but the call is a save; Spring Data's merge() looks the row up first.</li>
 *   <li>{@code write_loop}: INSERT, UPDATE or DELETE one row at a time.</li>
 * </ul>
 */
@Component
public class NPlusOneDetector {

    public static final int DEFAULT_MIN_REPEATS = 5;

    private static final Set<String> OPERATIONS = Set.of("SELECT", "INSERT", "UPDATE", "DELETE");
    private static final Pattern TABLE = Pattern.compile("\\b(?:from|into|update|join) ([\\w.\"`]+)");
    private static final Pattern SAVE = Pattern.compile("\\.(save|saveAndFlush|saveAll|merge)\\b");

    /** One span of the request, as much as the detector needs. */
    public record TraceSpan(String spanId, String parentSpanId, String name, String category, long startNs,
                            double durationMs, String codeFunction, String dbOperation, String dbTable, String sql) {

        boolean isDb() {
            return "db".equals(category);
        }

        /** How the span reads in a call path: OrderRepository.findById, or the span name. */
        String label() {
            return codeFunction != null ? codeFunction : name;
        }
    }

    /** One statement that repeated. */
    public record NPlusOne(
            String shapeHash,     // the same for this statement in every request
            String kind,          // lazy_load, repository_loop, select_before_save, write_loop
            String operation,     // SELECT, INSERT, UPDATE, DELETE
            String table,
            String title,         // e.g. N+1 query on order_item (12×)
            String sql,           // the first of the repeated statements, as recorded
            int count,
            double totalMs,       // time spent in all of them together
            String loopSpanId,    // the span all of them run under: where the loop is
            String location,      // the call path down to that span, e.g. GET /api/orders → OrderService.list
            String caller,        // the call each query went through, e.g. OrderRepository.findById; null for lazy loads
            String suggestion,
            List<String> spanIds  // the repeated db spans
    ) {}

    private final int minRepeats;

    public NPlusOneDetector(@Value("${logss.n-plus-one.min-repeats:" + DEFAULT_MIN_REPEATS + "}") int minRepeats) {
        this.minRepeats = Math.max(2, minRepeats);
    }

    /** Biggest cost first. Spans may come in any order. */
    public List<NPlusOne> detect(List<TraceSpan> spans) {
        Map<String, TraceSpan> byId = new HashMap<>();
        spans.forEach(span -> byId.put(span.spanId(), span));

        // Statements by shape, each in the order it ran.
        Map<String, List<TraceSpan>> byShape = new LinkedHashMap<>();
        spans.stream()
                .filter(TraceSpan::isDb)
                .sorted(Comparator.comparingLong(TraceSpan::startNs))
                .forEach(span -> {
                    String shape = shapeOf(span.sql(), span.name());
                    if (shape != null) byShape.computeIfAbsent(shape, key -> new ArrayList<>()).add(span);
                });

        List<NPlusOne> found = new ArrayList<>();
        byShape.forEach((shape, group) -> {
            if (group.size() < minRepeats) return;

            TraceSpan first = group.getFirst();
            String operation = first.dbOperation() != null
                    ? first.dbOperation().toUpperCase(Locale.ROOT)
                    : SqlShapes.operation(shape);
            if (!OPERATIONS.contains(operation)) return;   // BEGIN, COMMIT, SET ...: not a data access loop

            found.add(describe(shape, operation, group, byId));
        });

        found.sort(Comparator.comparingDouble(NPlusOne::totalMs).reversed()
                .thenComparing(Comparator.comparingInt(NPlusOne::count).reversed()));
        return found;
    }

    /** The shape spans are grouped by: the normalized SQL, or the span name when no SQL was recorded. */
    public static String shapeOf(String sql, String name) {
        if (sql != null && !sql.isBlank()) return SqlShapes.normalize(sql);
        if (name != null && !name.isBlank()) return name.trim();
        return null;
    }

    private NPlusOne describe(String shape, String operation, List<TraceSpan> group, Map<String, TraceSpan> byId) {
        TraceSpan first = group.getFirst();
        String table = first.dbTable() != null ? first.dbTable() : tableOf(shape);
        double totalMs = group.stream().mapToDouble(TraceSpan::durationMs).sum();

        TraceSpan loop = commonAncestor(group, byId);
        String location = loop == null ? null : path(loop, byId);

        // Lazy loads run straight under the loop; a repository call puts a span of its own around each query.
        long direct = group.stream().filter(span -> loop != null && loop.spanId().equals(span.parentSpanId())).count();
        String caller = direct * 2 > group.size() ? null : mostCommonParent(group, byId);

        String kind;
        if (!operation.equals("SELECT")) {
            kind = "write_loop";
        } else if (caller == null) {
            kind = "lazy_load";
        } else if (SAVE.matcher(caller).find()) {
            kind = "select_before_save";
        } else {
            kind = "repository_loop";
        }

        int count = group.size();
        String on = table == null ? "" : " on " + table;
        String title = switch (kind) {
            case "select_before_save" -> "Extra SELECT before each save" + on + " (" + count + "×)";
            case "write_loop" -> "N+1 " + operation.toLowerCase(Locale.ROOT)
                    + (table == null ? "" : (operation.equals("INSERT") ? " into " : " on ") + table) + " (" + count + "×)";
            default -> "N+1 query" + on + " (" + count + "×)";
        };

        return new NPlusOne(SqlShapes.hash(shape), kind, operation, table, title,
                first.sql() != null ? first.sql() : first.name(), count, round(totalMs),
                loop == null ? null : loop.spanId(), location, caller,
                suggestion(kind, operation, table, caller, loop),
                group.stream().map(TraceSpan::spanId).toList());
    }

    private static String suggestion(String kind, String operation, String table, String caller, TraceSpan loop) {
        String rows = table == null ? "the related rows" : table;
        String where = loop == null ? "a loop" : loop.label();
        return switch (kind) {
            case "lazy_load" -> "Each item loads its " + rows + " with a separate query: a lazy relation is read inside "
                    + where + " (or while the response is serialized). Load it together with the parent query: "
                    + "JOIN FETCH or @EntityGraph on the repository method, or @BatchSize on the relation "
                    + "(or hibernate.default_batch_fetch_size) to load it in batches.";
            case "repository_loop" -> caller + " is called once per item inside " + where + ". Collect the keys first and "
                    + "load them in one query (findAllById, or WHERE … IN (:ids)), then look them up in a Map.";
            case "select_before_save" -> caller + " runs a SELECT before every write: Spring Data calls merge() for an "
                    + "entity whose id is already set. Implement Persistable#isNew() (or add a @Version field) so new "
                    + "entities are persisted directly, and save them together with saveAll.";
            default -> switch (operation) {
                case "INSERT" -> "Rows are inserted one statement at a time. Turn on JDBC batching "
                        + "(spring.jpa.properties.hibernate.jdbc.batch_size=50 and hibernate.order_inserts=true) and save "
                        + "with saveAll. Hibernate cannot batch inserts with IDENTITY ids, so use a SEQUENCE id.";
                case "UPDATE" -> "Rows are updated one statement at a time. Turn on JDBC batching "
                        + "(hibernate.jdbc.batch_size and hibernate.order_updates=true), or change them all with one "
                        + "@Modifying UPDATE query.";
                default -> "Rows are deleted one statement at a time. Use deleteAllByIdInBatch / deleteAllInBatch, or one "
                        + "@Modifying DELETE … WHERE id IN (:ids) query.";
            };
        };
    }

    /** The deepest span all of the group runs under, or null when they share none (their parents never arrived). */
    private static TraceSpan commonAncestor(List<TraceSpan> group, Map<String, TraceSpan> byId) {
        List<TraceSpan> candidates = ancestors(group.getFirst(), byId);
        List<Set<String>> others = group.subList(1, group.size()).stream()
                .map(span -> {
                    Set<String> ids = new HashSet<>();
                    ancestors(span, byId).forEach(ancestor -> ids.add(ancestor.spanId()));
                    return ids;
                })
                .toList();

        for (TraceSpan candidate : candidates) {
            if (others.stream().allMatch(ids -> ids.contains(candidate.spanId()))) return candidate;
        }
        return null;
    }

    /** Parent first, root last. */
    private static List<TraceSpan> ancestors(TraceSpan span, Map<String, TraceSpan> byId) {
        List<TraceSpan> chain = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        TraceSpan current = span.parentSpanId() == null ? null : byId.get(span.parentSpanId());
        while (current != null && seen.add(current.spanId())) {
            chain.add(current);
            current = current.parentSpanId() == null ? null : byId.get(current.parentSpanId());
        }
        return chain;
    }

    /** GET /api/orders → OrderController.list → OrderService.list */
    private static String path(TraceSpan loop, Map<String, TraceSpan> byId) {
        List<String> labels = new ArrayList<>();
        labels.add(loop.label());
        ancestors(loop, byId).forEach(span -> labels.add(span.label()));
        Collections.reverse(labels);

        // An instrumentation often wraps a call in two spans with the same name; say it once.
        List<String> path = new ArrayList<>();
        for (String label : labels) {
            if (path.isEmpty() || !path.getLast().equals(label)) path.add(label);
        }
        return String.join(" → ", path);
    }

    private static String mostCommonParent(List<TraceSpan> group, Map<String, TraceSpan> byId) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (TraceSpan span : group) {
            TraceSpan parent = span.parentSpanId() == null ? null : byId.get(span.parentSpanId());
            if (parent != null) counts.merge(parent.label(), 1, Integer::sum);
        }
        return counts.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    private static String tableOf(String shape) {
        Matcher matcher = TABLE.matcher(shape);
        return matcher.find() ? matcher.group(1).replaceAll("[\"`]", "") : null;
    }

    private static double round(double ms) {
        return Math.round(ms * 100) / 100.0;
    }
}
