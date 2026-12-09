import { get_trace } from "../api.js";
import { POLL_MS, use_polling } from "../hooks.js";
import { class_names, format_ms, status_class, time_ago } from "../format.js";
import { SpanTree } from "./span_tree.js";
import { NPlusOneList } from "./n_plus_one_list.js";
import { HttpExchange } from "./http_exchange.js";

export function TraceView({ trace_id, paused }) {
    const detail = use_polling(
        () => get_trace(trace_id),
        trace_id,
        POLL_MS,
        paused,
    );
    const trace = detail.data?.trace;

    if (detail.error && !trace)
        return <div className="empty error_text">{detail.error}</div>;
    if (!trace) return <div className="empty muted">Loading…</div>;

    const spans = detail.data.spans;
    const n_plus_one = detail.data.nPlusOne ?? [];
    const total_ms = trace.durationMs ?? end_of(spans);
    const repeated_ids = new Set(n_plus_one.flatMap((found) => found.spanIds));
    const server_span = spans.find((span) => span.category === "http_server");

    return (
        <article className="trace">
            <header className="trace_head">
                <h2 className="trace_title">
                    {trace.method && (
                        <span className="method">{trace.method}</span>
                    )}
                    {trace.route ?? trace.name ?? "unknown"}
                    <span
                        className={class_names(
                            "status",
                            status_class(trace.statusCode),
                        )}
                    >
                        {trace.statusCode ?? "···"}
                    </span>
                </h2>
                <div className="stats">
                    <Stat
                        label="Duration"
                        value={format_ms(trace.durationMs)}
                    />
                    <Stat label="Spans" value={trace.spanCount} />
                    <Stat label="SQL queries" value={trace.dbCount} />
                    <Stat
                        label="Errors"
                        value={trace.errorCount}
                        is_error={trace.errorCount > 0}
                    />
                    <Stat
                        label="N+1"
                        value={n_plus_one.length}
                        is_warn={n_plus_one.length > 0}
                    />
                </div>
                <p className="trace_meta muted small">
                    {trace.service ?? "unknown service"} ·{" "}
                    {time_ago(trace.startTime)} · trace{" "}
                    <code>{trace.traceId}</code>
                    {!trace.complete && " · still receiving spans"}
                </p>
            </header>
            {server_span && <HttpExchange span={server_span} />}
            <NPlusOneList items={n_plus_one} />
            <SpanTree
                spans={spans}
                total_ms={total_ms}
                repeated_ids={repeated_ids}
            />
        </article>
    );
}

function Stat({ label, value, is_error, is_warn }) {
    return (
        <div
            className={class_names(
                "stat",
                is_error && "stat_error",
                is_warn && "stat_warn",
            )}
        >
            <span className="stat_value">{value}</span>
            <span className="stat_label">{label}</span>
        </div>
    );
}

/** Until the root arrives there is no trace duration, so use the latest end of any span. */
function end_of(spans) {
    let end = 0;
    const walk = (nodes) =>
        nodes.forEach((span) => {
            end = Math.max(end, span.startOffsetMs + span.durationMs);
            walk(span.children ?? []);
        });
    walk(spans);
    return end;
}
