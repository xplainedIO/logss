import { useState } from "react";
import { class_names } from "../format.js";

/**
 * What an HTTP request received and sent back. The bodies come from the logss agent extension;
 * without it, a span has no request or response and nothing is shown.
 */
export function HttpExchange({ span }) {
    if (!span.request && !span.response) return null;

    return (
        <section className="http_exchange" aria-label="Request and response">
            <BodyBlock
                title="Request"
                body={span.request}
                empty_text="No request body"
            />
            <BodyBlock
                title={`Response${span.httpStatus ? ` · ${span.httpStatus}` : ""}`}
                body={span.response}
                empty_text="No response body"
                is_error={span.httpStatus >= 400}
            />
        </section>
    );
}

export function BodyBlock({ title, body, empty_text, is_error }) {
    const [is_raw, set_raw] = useState(false);
    const pretty = body?.body != null ? pretty_json(body.body) : null;
    const shown = is_raw || pretty == null ? body?.body : pretty;

    return (
        <div className={class_names("body_block", is_error && "is_error")}>
            <header className="body_head">
                <span className="body_title">{title}</span>
                {body?.contentType && (
                    <span className="body_type">{body.contentType}</span>
                )}
                {body?.size != null && (
                    <span className="body_size muted">
                        {format_bytes(body.size)}
                    </span>
                )}
                {pretty != null && (
                    <button
                        className="body_toggle"
                        onClick={() => set_raw(!is_raw)}
                    >
                        {is_raw ? "Pretty" : "Raw"}
                    </button>
                )}
            </header>
            {shown != null ? (
                <pre className="body_text">{shown}</pre>
            ) : (
                <p className="body_empty muted small">
                    {body?.size
                        ? `Binary content, ${format_bytes(body.size)}, not recorded`
                        : empty_text}
                </p>
            )}
            {body?.truncated && (
                <p className="body_note muted small">
                    Cut off: only the first part of {format_bytes(body.size)}{" "}
                    was recorded.
                </p>
            )}
        </div>
    );
}

/** Indented JSON, or null when the text is not JSON (or was cut off mid-way). */
function pretty_json(text) {
    const start = text.trimStart()[0];
    if (start !== "{" && start !== "[") return null;
    try {
        return JSON.stringify(JSON.parse(text), null, 2);
    } catch {
        return null;
    }
}

function format_bytes(size) {
    if (size < 1024) return `${size} B`;
    if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`;
    return `${(size / 1024 / 1024).toFixed(1)} MB`;
}
