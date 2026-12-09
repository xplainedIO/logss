import { useState } from "react";
import { category_labels, class_names, format_ms } from "../format.js";
import { BodyBlock } from "./http_exchange.js";

/**
 * The call tree with a waterfall: request → controller → service → repository → db, one level per span.
 * Siblings next to each other with the same name and SQL (a loop) are folded into one "×N" row.
 */

const INDENT_PX = 18;

function fold_key(span) {
    return `${span.name}\u0000${span.sql ?? ""}\u0000${span.httpUrl ?? ""}`;
}

/** Groups consecutive siblings with the same fold_key: [{ key, spans: [...] }]. */
function fold_siblings(spans) {
    const groups = [];
    for (const span of spans) {
        const last = groups[groups.length - 1];
        if (last && last.key === fold_key(span)) last.spans.push(span);
        else groups.push({ key: fold_key(span), spans: [span] });
    }
    return groups;
}

function span_subtitle(span) {
    if (span.sql) return span.sql.replace(/\s+/g, " ").trim();
    if (span.category === "http_client")
        return [span.httpUrl, span.httpStatus].filter(Boolean).join(" → ");
    if (span.codeFunction && span.codeFunction !== span.name)
        return span.codeFunction;
    return undefined;
}

/** repeated_ids: ids of the spans that are part of an N+1 query; they and the rows folding them are marked. */
export function SpanTree({ spans, total_ms, repeated_ids = new Set() }) {
    const timeline = { total_ms: Math.max(total_ms, 0.001), repeated_ids };
    return (
        <div className="tree" role="tree">
            <div className="tree_head">
                <span>Call</span>
                <span className="num">Time</span>
                <span className="timeline_scale">
                    <span>0</span>
                    <span>{format_ms(total_ms / 2)}</span>
                    <span>{format_ms(total_ms)}</span>
                </span>
            </div>
            <Siblings spans={spans} level={0} timeline={timeline} />
        </div>
    );
}

function Siblings({ spans, level, timeline }) {
    return fold_siblings(spans).map((group) =>
        group.spans.length === 1 ? (
            <SpanRow
                key={group.spans[0].spanId}
                span={group.spans[0]}
                level={level}
                timeline={timeline}
            />
        ) : (
            <GroupRow
                key={group.spans[0].spanId}
                group={group}
                level={level}
                timeline={timeline}
            />
        ),
    );
}

function SpanRow({ span, level, timeline }) {
    const children = span.children ?? [];
    const [is_open, set_open] = useState(level < 8);
    const [show_details, set_show_details] = useState(false);

    return (
        <>
            <Row
                level={level}
                is_expandable={children.length > 0}
                is_open={is_open}
                on_toggle={() => set_open(!is_open)}
                on_select={() => set_show_details(!show_details)}
                is_selected={show_details}
                category={span.category}
                is_error={span.status === "error"}
                is_repeated={timeline.repeated_ids.has(span.spanId)}
                title={span.name}
                subtitle={span_subtitle(span)}
                duration_ms={span.durationMs}
                bars={[
                    { start: span.startOffsetMs, duration: span.durationMs },
                ]}
                timeline={timeline}
            />
            {show_details && <Details span={span} level={level} />}
            {is_open && children.length > 0 && (
                <Siblings
                    spans={children}
                    level={level + 1}
                    timeline={timeline}
                />
            )}
        </>
    );
}

function GroupRow({ group, level, timeline }) {
    const [is_open, set_open] = useState(false);
    const first = group.spans[0];
    const total = group.spans.reduce((sum, span) => sum + span.durationMs, 0);
    const failed = group.spans.filter((span) => span.status === "error").length;
    const subtitle = span_subtitle(first);

    return (
        <>
            <Row
                level={level}
                is_expandable
                is_open={is_open}
                on_toggle={() => set_open(!is_open)}
                on_select={() => set_open(!is_open)}
                is_selected={false}
                category={first.category}
                is_error={failed > 0}
                is_repeated={group.spans.some((span) =>
                    is_repeated_call(span, timeline.repeated_ids),
                )}
                title={first.name}
                count={group.spans.length}
                subtitle={
                    failed > 0
                        ? `${failed} of ${group.spans.length} failed${subtitle ? ` · ${subtitle}` : ""}`
                        : subtitle
                }
                duration_ms={total}
                is_sum
                bars={group.spans.map((span) => ({
                    start: span.startOffsetMs,
                    duration: span.durationMs,
                }))}
                timeline={timeline}
            />
            {is_open &&
                group.spans.map((span) => (
                    <SpanRow
                        key={span.spanId}
                        span={span}
                        level={level + 1}
                        timeline={timeline}
                    />
                ))}
        </>
    );
}

/** The span is a repeated query, or a call (e.g. OrderRepository.findById) that ran one. */
function is_repeated_call(span, repeated_ids) {
    return (
        repeated_ids.has(span.spanId) ||
        (span.children ?? []).some((child) => repeated_ids.has(child.spanId))
    );
}

function Row(props) {
    const { level, is_expandable, is_open, category, is_error, timeline } =
        props;
    return (
        <div
            className={class_names(
                "tree_row",
                `cat_${category}`,
                is_error && "is_error",
                props.is_selected && "selected",
            )}
            role="treeitem"
            aria-expanded={is_expandable ? is_open : undefined}
            aria-level={level + 1}
        >
            <div
                className="tree_name"
                style={{ paddingLeft: `${level * INDENT_PX}px` }}
            >
                <button
                    className="toggle"
                    onClick={props.on_toggle}
                    disabled={!is_expandable}
                    aria-label={is_open ? "Collapse" : "Expand"}
                >
                    {is_expandable ? (is_open ? "▾" : "▸") : ""}
                </button>
                <button className="tree_label" onClick={props.on_select}>
                    <span className="cat_tag">
                        {category_labels[category] ?? category}
                    </span>
                    <span className="span_name">{props.title}</span>
                    {props.count != null && (
                        <span className="badge badge_repeat">
                            ×{props.count}
                        </span>
                    )}
                    {is_error && (
                        <span className="badge badge_error">error</span>
                    )}
                    {props.is_repeated && (
                        <span className="badge badge_warn">N+1</span>
                    )}
                    {props.subtitle && (
                        <span className="span_sub">{props.subtitle}</span>
                    )}
                </button>
            </div>
            <div
                className="num"
                title={props.is_sum ? "Total time of all calls" : undefined}
            >
                {props.is_sum ? "Σ " : ""}
                {format_ms(props.duration_ms)}
            </div>
            <div className="timeline" aria-hidden="true">
                {props.bars.map((bar, index) => (
                    <span
                        key={index}
                        className="bar"
                        style={{
                            left: `${(bar.start / timeline.total_ms) * 100}%`,
                            width: `max(2px, ${(bar.duration / timeline.total_ms) * 100}%)`,
                        }}
                    />
                ))}
            </div>
        </div>
    );
}

function Details({ span, level }) {
    const fields = [
        ["Code", span.codeFunction],
        ["Operation", span.dbOperation],
        ["Table", span.dbTable],
        [
            "HTTP",
            [span.httpMethod, span.httpUrl].filter(Boolean).join(" ") ||
                undefined,
        ],
        [
            "Status",
            span.httpStatus ??
                (span.status !== "unset" ? span.status : undefined),
        ],
        ["Starts at", format_ms(span.startOffsetMs)],
        ["Span id", span.spanId],
    ];
    return (
        <div
            className="details"
            style={{ marginLeft: `${level * INDENT_PX + 26}px` }}
        >
            {span.sql && <pre className="sql">{span.sql}</pre>}
            {span.request && <BodyBlock title="Request" body={span.request} />}
            {span.response && (
                <BodyBlock
                    title="Response"
                    body={span.response}
                    is_error={span.httpStatus >= 400}
                />
            )}
            <dl className="detail_list">
                {fields
                    .filter(([, value]) => value != null && value !== "")
                    .map(([label, value]) => (
                        <div key={label} className="detail_item">
                            <dt>{label}</dt>
                            <dd>{value}</dd>
                        </div>
                    ))}
            </dl>
        </div>
    );
}
