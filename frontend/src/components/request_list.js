import { useEffect, useRef } from "react";
import { class_names, format_ms, status_class, time_ago } from "../format.js";

export function RequestList({
    traces,
    selected_id,
    on_select,
    live,
    has_older,
    older,
}) {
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
            <ListEnd live={live} has_older={has_older} older={older} />
        </ul>
    );
}

/**
 * The last row of the list. While paused it loads the next older page as soon as it scrolls into view
 * (infinite scroll); while live it only says that pausing lets you go further back.
 */
function ListEnd({ live, has_older, older }) {
    const sentinel = useRef(null);
    const load_more = useRef(older.load_more);
    load_more.current = older.load_more;

    const can_load = !live && older.has_more && !older.loading && !older.error;

    useEffect(() => {
        const element = sentinel.current;
        if (!element || !can_load) return;
        // The list scrolls inside its pane, not the window. Start loading 300px before the end is reached.
        const observer = new IntersectionObserver(
            ([entry]) => {
                if (entry.isIntersecting) load_more.current();
            },
            { root: element.closest(".list_pane"), rootMargin: "300px" },
        );
        observer.observe(element);
        return () => observer.disconnect();
        // A new observer after each page: if the end is still in view, it fires again and loads the next one.
    }, [can_load, older.traces.length]);

    let text = null;
    if (live) {
        if (has_older) text = "Pause to scroll back to older requests";
    } else if (older.error) {
        text = (
            <>
                Could not load older requests: {older.error}.{" "}
                <button className="link_button" onClick={older.load_more}>
                    Try again
                </button>
            </>
        );
    } else if (older.loading) {
        text = "Loading older requests…";
    } else if (!older.has_more) {
        text = "No older requests";
    }

    return (
        <li ref={sentinel} className="list_end muted small" aria-live="polite">
            {text}
        </li>
    );
}
