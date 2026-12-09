import { list_routes } from "../api.js";
import { POLL_MS, use_polling } from "../hooks.js";
import { class_names, format_ms, time_ago } from "../format.js";

export function RoutesView({ on_open_route }) {
    const routes = use_polling(list_routes, "routes", POLL_MS);

    if (routes.error && !routes.data)
        return <div className="empty error_text">{routes.error}</div>;
    if (!routes.data) return <div className="empty muted">Loading…</div>;
    if (routes.data.length === 0)
        return <div className="empty muted">No routes yet.</div>;

    const now = Date.now();
    return (
        <div className="table_wrap">
            <table className="routes_table">
                <thead>
                    <tr>
                        <th>Route</th>
                        <th className="num">Calls</th>
                        <th className="num">Avg time</th>
                        <th className="num">Max time</th>
                        <th className="num">Avg queries</th>
                        <th className="num">Errors</th>
                        <th
                            className="num"
                            title="Calls with at least one N+1 query"
                        >
                            N+1 calls
                        </th>
                        <th className="num">Last call</th>
                    </tr>
                </thead>
                <tbody>
                    {routes.data.map((route) => (
                        <tr
                            key={`${route.method} ${route.route}`}
                            onClick={() =>
                                on_open_route(route.method, route.route)
                            }
                        >
                            <td>
                                {route.method && (
                                    <span className="method">
                                        {route.method}
                                    </span>
                                )}
                                <span className="route_name">
                                    {route.route}
                                </span>
                            </td>
                            <td className="num">{route.calls}</td>
                            <td className="num">
                                {format_ms(route.avgDurationMs)}
                            </td>
                            <td className="num">
                                {format_ms(route.maxDurationMs)}
                            </td>
                            <td className="num">{route.avgDbCount}</td>
                            <td
                                className={class_names(
                                    "num",
                                    route.errorCount > 0 && "error_text",
                                )}
                            >
                                {route.errorCount}
                            </td>
                            <td
                                className={class_names(
                                    "num",
                                    route.nPlusOneCalls > 0 && "warn_text",
                                )}
                            >
                                {route.nPlusOneCalls}
                            </td>
                            <td className="num muted">
                                {time_ago(route.lastSeen, now)}
                            </td>
                        </tr>
                    ))}
                </tbody>
            </table>
        </div>
    );
}
