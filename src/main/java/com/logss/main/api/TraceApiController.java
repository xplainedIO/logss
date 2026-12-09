package com.logss.main.api;

import com.logss.main.api.TraceViews.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Read-only JSON API over the stored requests.
 * <pre>
 * GET /api/traces?limit=50&before=&service=&method=&route=&http=true&errors=true&nPlusOne=true   newest first
 * GET /api/traces/{traceId}       one request, its N+1 queries and its call tree (an id prefix works)
 * GET /api/routes                 every route, added up
 * GET /api/n-plus-one             every N+1 statement per route, added up over the stored requests
 * </pre>
 */
@RestController
@RequestMapping("/api")
public class TraceApiController {

    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 500;
    private static final int MIN_PREFIX = 6;

    private final TraceQueries queries;

    TraceApiController(TraceQueries queries) {
        this.queries = queries;
    }

    @GetMapping("/traces")
    public TracePage list(@RequestParam(defaultValue = "" + DEFAULT_LIMIT) int limit,
                          @RequestParam(required = false) Long before,
                          @RequestParam(required = false) String service,
                          @RequestParam(required = false) String method,
                          @RequestParam(required = false) String route,
                          @RequestParam(defaultValue = "false") boolean http,
                          @RequestParam(defaultValue = "false") boolean errors,
                          @RequestParam(defaultValue = "false") boolean nPlusOne) {

        int size = Math.clamp(limit, 1, MAX_LIMIT);
        List<TraceSummary> traces = queries.list(size, before, blankToNull(service), blankToNull(method),
                blankToNull(route), http, errors, nPlusOne);

        // A full page means there may be more; the next page starts below the oldest one here.
        Long nextBefore = traces.size() == size ? traces.getLast().startNs() : null;
        return new TracePage(traces, nextBefore);
    }

    @GetMapping("/traces/{traceId}")
    public ResponseEntity<?> get(@PathVariable String traceId) {
        String id = traceId.toLowerCase();
        if (id.length() < MIN_PREFIX || !id.matches("[0-9a-f]+")) {
            return error(HttpStatus.BAD_REQUEST, "A trace id is hex, and a prefix needs at least " + MIN_PREFIX + " characters");
        }

        List<String> matches = queries.resolveId(id);
        if (matches.isEmpty()) {
            return error(HttpStatus.NOT_FOUND, "No stored trace matches " + id);
        }
        if (matches.size() > 1) {
            return error(HttpStatus.CONFLICT, "More than one trace starts with " + id + "; use more characters");
        }

        return queries.find(matches.getFirst())
                .<ResponseEntity<?>>map(trace -> ResponseEntity.ok(new TraceDetail(trace, queries.nPlusOne(trace.traceId()), queries.tree(trace.traceId(), trace.startNs()))))
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "No stored trace matches " + id));
    }

    @GetMapping("/routes")
    public List<RouteSummary> routes() {
        return queries.routes();
    }

    @GetMapping("/n-plus-one")
    public List<NPlusOneSummary> nPlusOne() {
        return queries.nPlusOneByRoute();
    }

    private static ResponseEntity<?> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ApiError(message));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
