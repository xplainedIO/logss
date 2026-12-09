import { useState } from "react";
import { list_traces } from "./api.js";
import {
    POLL_MS,
    use_hash_path,
    use_older_pages,
    use_polling,
} from "./hooks.js";
import { class_names } from "./format.js";
import { RequestList } from "./components/request_list.js";
import { TraceView } from "./components/trace_view.js";
import { RoutesView } from "./components/routes_view.js";

const METHODS = ["GET", "POST", "PUT", "PATCH", "DELETE"];
const PAGE_SIZE = 100;

// Pages: #/requests, #/requests/<trace_id>, #/routes
export function App() {
    const [path, navigate] = use_hash_path();
    const [filters, set_filters] = useState({});
    const [live, set_live] = useState(true);
    const [, section, trace_id] = path.split("/");
    const on_routes = section === "routes";

    const traces = use_polling(
        () => list_traces(filters, PAGE_SIZE),
        JSON.stringify(filters),
        POLL_MS,
        !live,
    );

    // Infinite scroll, only while paused: older pages are added below the frozen first page.
    const older = use_older_pages(
        (before) => list_traces(filters, PAGE_SIZE, before),
        traces.data,
        JSON.stringify(filters),
        !live,
    );
    const all_traces = traces.data
        ? without_duplicates([...traces.data.traces, ...older.traces])
        : [];

    return (
        <div className="app">
            <header className="topbar">
                <h1 className="logo">logss</h1>
                <nav className="tabs">
                    <a
                        href="#/requests"
                        className={class_names("tab", !on_routes && "active")}
                    >
                        Requests
                    </a>
                    <a
                        href="#/routes"
                        className={class_names("tab", on_routes && "active")}
                    >
                        Routes
                    </a>
                </nav>

                {!on_routes && (
                    <div className="filters">
                        <button
                            type="button"
                            className="pause_button"
                            onClick={() => set_live(!live)}
                            aria-label={live ? "Pause updates" : "Resume updates"}
                            title={live ? "Pause updates" : "Resume updates"}
                        >
                            <svg
                                viewBox="0 0 16 16"
                                width="16"
                                height="16"
                                aria-hidden="true"
                            >
                                {live ? (
                                    <path d="M4 2h3v12H4zM9 2h3v12H9z" />
                                ) : (
                                    <path d="M4 2l10 6-10 6z" />
                                )}
                            </svg>
                        </button>
                        <select
                            className="field"
                            aria-label="Method"
                            value={filters.method ?? ""}
                            onChange={(event) =>
                                set_filters({
                                    ...filters,
                                    method: event.target.value || undefined,
                                })
                            }
                        >
                            <option value="">Any method</option>
                            {METHODS.map((method) => (
                                <option key={method}>{method}</option>
                            ))}
                        </select>
                        <input
                            className="field route_field"
                            aria-label="Route"
                            placeholder="Route, e.g. /api/orders"
                            value={filters.route ?? ""}
                            onChange={(event) =>
                                set_filters({
                                    ...filters,
                                    route: event.target.value || undefined,
                                })
                            }
                        />
                        <label className="check">
                            <input
                                type="checkbox"
                                checked={!!filters.http}
                                onChange={(event) =>
                                    set_filters({
                                        ...filters,
                                        http: event.target.checked || undefined,
                                    })
                                }
                            />
                            HTTP only
                        </label>
                        <label className="check">
                            <input
                                type="checkbox"
                                checked={!!filters.errors}
                                onChange={(event) =>
                                    set_filters({
                                        ...filters,
                                        errors:
                                            event.target.checked || undefined,
                                    })
                                }
                            />
                            Errors only
                        </label>
                        <label className="check">
                            <input
                                type="checkbox"
                                checked={!!filters.n_plus_one}
                                onChange={(event) =>
                                    set_filters({
                                        ...filters,
                                        n_plus_one:
                                            event.target.checked || undefined,
                                    })
                                }
                            />
                            N+1 only
                        </label>
                    </div>
                )}

                <span
                    className={class_names(
                        "live",
                        !live && "paused",
                        live && traces.error && "down",
                    )}
                    title={
                        live
                            ? (traces.error ??
                              `Updating every ${POLL_MS / 1000} seconds`)
                            : "Paused: not fetching new data"
                    }
                >
                    {!live ? "paused" : traces.error ? "disconnected" : "live"}
                </span>
            </header>

            {on_routes ? (
                <main className="single">
                    <RoutesView
                        on_open_route={(method, route) => {
                            set_filters({ method, route });
                            navigate("/requests");
                        }}
                    />
                </main>
            ) : (
                <main className="split">
                    <section className="pane list_pane" aria-label="Requests">
                        {traces.data ? (
                            <RequestList
                                traces={all_traces}
                                selected_id={trace_id}
                                on_select={(id) => navigate(`/requests/${id}`)}
                                live={live}
                                has_older={traces.data.nextBefore != null}
                                older={older}
                            />
                        ) : (
                            <div className="empty muted">
                                {traces.error ?? "Loading…"}
                            </div>
                        )}
                    </section>
                    <section
                        className="pane detail_pane"
                        aria-label="Request detail"
                    >
                        {trace_id ? (
                            <TraceView
                                key={trace_id}
                                trace_id={trace_id}
                                paused={!live}
                            />
                        ) : (
                            <div className="empty muted">
                                Pick a request to see what it did: each layer it
                                went through, every query and outgoing call.
                            </div>
                        )}
                    </section>
                </main>
            )}
        </div>
    );
}

/** The first page can overlap the next one if it was fetched again; keep the first copy of each request. */
function without_duplicates(traces) {
    const seen = new Set();
    return traces.filter((trace) => {
        if (seen.has(trace.traceId)) return false;
        seen.add(trace.traceId);
        return true;
    });
}
