import { format_ms } from "../format.js";

const KIND_LABELS = {
    lazy_load: "lazy loading",
    repository_loop: "repository call in a loop",
    select_before_save: "select before save",
    write_loop: "one write per row",
};

/** The N+1 queries of one request, biggest cost first, each with where it runs and how to fix it. */
export function NPlusOneList({ items }) {
    if (items.length === 0) return null;

    return (
        <section className="n_plus_one_list" aria-label="N+1 queries">
            {items.map((item) => (
                <article key={item.shapeHash} className="n_plus_one">
                    <header className="n_plus_one_head">
                        <span className="n_plus_one_title">{item.title}</span>
                        <span className="badge badge_warn">
                            {KIND_LABELS[item.kind] ?? item.kind}
                        </span>
                        <span className="num muted">
                            Σ {format_ms(item.totalMs)}
                        </span>
                    </header>
                    {item.location && (
                        <p className="n_plus_one_where small">
                            in <code>{item.location}</code>
                            {item.caller && (
                                <>
                                    {" "}
                                    via <code>{item.caller}</code>
                                </>
                            )}
                        </p>
                    )}
                    {item.sql && <pre className="sql">{item.sql}</pre>}
                    <p className="n_plus_one_fix small">
                        <strong>Fix:</strong> {item.suggestion}
                    </p>
                </article>
            ))}
        </section>
    );
}
