import { useState } from "react";
import { list_traces } from "./api.js";
import { use_hash_path, use_polling } from "./hooks.js";
import { class_names } from "./format.js";
import { RequestList } from "./components/request_list.js";
import { TraceView } from "./components/trace_view.js";
import { RoutesView } from "./components/routes_view.js";

const METHODS = ["GET", "POST", "PUT", "PATCH", "DELETE"];

// Pages: #/requests, #/requests/<trace_id>, #/routes
export function App() {
    const [path, navigate] = use_hash_path();
    const [filters, set_filters] = useState({});
    const [, section, trace_id] = path.split("/");
    const on_routes = section === "routes";

    const traces = use_polling(
        () => list_traces(filters),
        JSON.stringify(filters),
        2000,
    );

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
                    className={class_names("live", traces.error && "down")}
                    title={traces.error ?? "Updating every 2 seconds"}
                >
                    {traces.error ? "disconnected" : "live"}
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
                                traces={traces.data.traces}
                                selected_id={trace_id}
                                on_select={(id) => navigate(`/requests/${id}`)}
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
                            <TraceView key={trace_id} trace_id={trace_id} />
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
