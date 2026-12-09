// Calls to the logss JSON API (com.logss.main.api.TraceApiController).

async function get_json(path) {
    const response = await fetch(path, {
        headers: { Accept: "application/json" },
    });
    if (!response.ok) {
        const body = await response.json().catch(() => null);
        throw new Error(
            body?.error ?? `${response.status} ${response.statusText}`,
        );
    }
    return response.json();
}

/**
 * filters: { method, route, http, errors, n_plus_one } — all optional. `before` (a startNs) returns the
 * page older than that request. Returns { traces, nextBefore }; nextBefore is null on the last page.
 */
export function list_traces(filters, limit = 100, before = null) {
    const params = new URLSearchParams({ limit: String(limit) });
    if (before != null) params.set("before", String(before));
    if (filters.method) params.set("method", filters.method);
    if (filters.route) params.set("route", filters.route);
    if (filters.http) params.set("http", "true");
    if (filters.errors) params.set("errors", "true");
    if (filters.n_plus_one) params.set("nPlusOne", "true");
    return get_json(`/api/traces?${params}`);
}

/** { trace, nPlusOne, spans } where spans is the call tree, each span with its children. */
export function get_trace(trace_id) {
    return get_json(`/api/traces/${encodeURIComponent(trace_id)}`);
}

export function list_routes() {
    return get_json("/api/routes");
}
