package com.logss.main.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** The JSON shapes the API returns. Empty fields are left out to keep responses short. */
final class TraceViews {

    private TraceViews() {}

    /** One request or job, as stored in the traces table. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TraceSummary(
            String traceId,
            String service,
            String instanceId,
            String name,
            String method,
            String route,
            Integer statusCode,
            long startNs,
            Instant startTime,
            Double durationMs,
            int spanCount,
            int dbCount,
            int errorCount,
            int nPlusOneCount,     // statements that repeated as N+1 queries
            boolean complete       // false until the root span has arrived
    ) {}

    /** A page of requests, newest first. Pass nextBefore as ?before= to get the next page. */
    // nextBefore is a nanosecond timestamp sent as a string: as a JSON number, JavaScript would round it
    // (it is above 2^53), and the next page would repeat or skip the request at the boundary.
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TracePage(List<TraceSummary> traces, String nextBefore) {}

    /** One span with the spans it called. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SpanNode(
            String spanId,
            String parentSpanId,
            String name,
            String category,
            int depth,
            double startOffsetMs,  // from the start of the trace
            double durationMs,
            String status,
            String codeFunction,
            String dbOperation,
            String dbTable,
            String sql,
            String httpMethod,
            String httpUrl,
            Integer httpStatus,
            HttpBody request,      // bodies of an incoming HTTP request, when the agent extension recorded them
            HttpBody response,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<SpanNode> children
    ) {
        SpanNode {
            children = children == null ? new ArrayList<>() : children;
        }
    }

    /** A request or response body. body is absent for binary content; size is the full size even when it was cut. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record HttpBody(String body, String contentType, Long size, boolean truncated) {}

    /** One request in full: its summary, its N+1 queries and its call tree. */
    record TraceDetail(TraceSummary trace, List<NPlusOneView> nPlusOne, List<SpanNode> spans) {}

    /** One statement that ran again and again in a request. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record NPlusOneView(
            String shapeHash,      // the same statement in other requests has the same hash
            String kind,           // lazy_load, repository_loop, select_before_save, write_loop
            String operation,
            String table,
            String title,
            String sql,
            int count,
            double totalMs,
            String loopSpanId,     // the span all of them run under
            String location,       // call path down to that span
            String caller,         // the call each query went through; absent for lazy loads
            String suggestion,
            List<String> spanIds
    ) {}

    /** One N+1 statement of one route, added up over every stored request of that route. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record NPlusOneSummary(
            String method,
            String route,
            String shapeHash,
            String kind,
            String operation,
            String table,
            String sql,
            String suggestion,
            int requests,          // stored requests that had it
            double avgCount,
            int maxCount,
            double avgTotalMs,
            String latestTraceId,
            Instant lastSeen
    ) {}

    /** Every stored call of one route, added up. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RouteSummary(
            String method,
            String route,
            int calls,
            Double avgDurationMs,
            Double maxDurationMs,
            double avgDbCount,
            int errorCount,
            int nPlusOneCalls,     // calls with at least one N+1 query
            Instant lastSeen
    ) {}

    record ApiError(String error) {}
}
