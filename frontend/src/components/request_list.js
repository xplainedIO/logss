import { class_names, format_ms, status_class, time_ago } from "../format.js";

export function RequestList({ traces, selected_id, on_select }) {
    if (traces.length === 0) {
        return (
            <div className="empty">
                <p>No requests yet.</p>
                <p className="muted">
                    Start your app with the OpenTelemetry agent pointed at{" "}
                    <code>http://localhost:4318</code> and call an endpoint.
                </p>
            </div>
        );
    }

    const now = Date.now();
    return (
        <ul className="request_list" role="listbox" aria-label="Requests">
            {traces.map((trace) => {
                const selected = trace.traceId === selected_id;
                const title = trace.route ?? trace.name ?? "unknown";
                return (
                    <li key={trace.traceId}>
                        <button
                            className={class_names(
                                "request_row",
                                selected && "selected",
                            )}
                            onClick={() => on_select(trace.traceId)}
                            role="option"
                            aria-selected={selected}
                        >
                            <span className="request_main">
                                {trace.method && (
                                    <span className="method">
                                        {trace.method}
                                    </span>
                                )}
                                <span className="request_name" title={title}>
                                    {title}
                                </span>
                            </span>
                            <span className="request_meta">
                                <span
                                    className={class_names(
                                        "status",
                                        status_class(trace.statusCode),
                                    )}
                                >
                                    {trace.statusCode ?? "···"}
                                </span>
                                <span className="num">
                                    {format_ms(trace.durationMs)}
                                </span>
                                <span className="num muted" title="SQL queries">
                                    {trace.dbCount} q
                                </span>
                                {trace.errorCount > 0 && (
                                    <span className="badge badge_error">
                                        {trace.errorCount} err
                                    </span>
                                )}
                                {trace.nPlusOneCount > 0 && (
                                    <span
                                        className="badge badge_warn"
                                        title="Queries that repeat once per item"
                                    >
                                        N+1
                                    </span>
                                )}
                                {!trace.complete && (
                                    <span className="badge badge_pending">
                                        open
                                    </span>
                                )}
                                <span className="muted when">
                                    {time_ago(trace.startTime, now)}
                                </span>
                            </span>
                        </button>
                    </li>
                );
            })}
        </ul>
    );
}
