export function format_ms(value) {
    if (value == null) return "–";
    if (value >= 1000) return `${(value / 1000).toFixed(2)} s`;
    if (value >= 100) return `${Math.round(value)} ms`;
    return `${value.toFixed(1)} ms`;
}

export function time_ago(iso, now = Date.now()) {
    const seconds = Math.max(
        0,
        Math.round((now - new Date(iso).getTime()) / 1000),
    );
    if (seconds < 5) return "just now";
    if (seconds < 60) return `${seconds}s ago`;
    const minutes = Math.round(seconds / 60);
    if (minutes < 60) return `${minutes}m ago`;
    const hours = Math.round(minutes / 60);
    if (hours < 24) return `${hours}h ago`;
    return new Date(iso).toLocaleDateString();
}

/** The CSS class for an HTTP status code. */
export function status_class(code) {
    if (code == null) return "status_none";
    if (code >= 500) return "status_5xx";
    if (code >= 400) return "status_4xx";
    return "status_ok";
}

/** Joins class names, skipping empty ones: class_names('row', is_open && 'open'). */
export function class_names(...names) {
    return names.filter(Boolean).join(" ");
}

export const category_labels = {
    http_server: "request",
    http_client: "http out",
    db: "db",
    messaging: "message",
    code: "code",
    other: "other",
};
