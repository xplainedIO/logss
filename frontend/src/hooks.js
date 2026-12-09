import { useEffect, useRef, useState } from "react";

/** How often the UI fetches new data while live. */
export const POLL_MS = 5000;

/**
 * Calls `load` now and then every `interval_ms` while the tab is visible. A new `key` starts again
 * (e.g. new filters). Pass interval_ms = 0 to load once. While `paused` it loads once (so a new key still
 * shows results) and does not repeat. Returns { data, error, loading }.
 */
export function use_polling(load, key, interval_ms, paused = false) {
    const [state, set_state] = useState({ loading: true });
    const load_ref = useRef(load);
    load_ref.current = load;

    useEffect(() => {
        let cancelled = false;
        let timer;
        let first = true;
        set_state((previous) => ({ ...previous, loading: true }));

        console.log({paused})

        const schedule = () => {
            console.log({ppp: paused, cancelled, interval_ms})
            console.log(!cancelled && !paused && interval_ms > 0)
            if (!cancelled && !paused && interval_ms > 0)
                timer = window.setTimeout(tick, interval_ms);
        };

        const tick = async () => {
            // A hidden tab skips the request but keeps the timer, so it catches up as soon as it is shown.
            if (document.hidden && !first) return schedule();
            first = false;
            try {
                const data = await load_ref.current();
                if (!cancelled) set_state({ data, loading: false });
            } catch (error) {
                if (!cancelled)
                    set_state((previous) => ({
                        ...previous,
                        error: error.message,
                        loading: false,
                    }));
            }
            schedule();
        };

        // if (!paused) tick();
        tick();

        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
    }, [key, interval_ms, paused]);

    return state;
}

/**
 * Pages older than `first_page` ({ traces, nextBefore }), loaded one at a time by `load_more` for infinite
 * scrolling. Only while `enabled`: a live first page keeps changing, so pages loaded below it would leave gaps.
 * Starts again (no older pages) when `key` changes, it is turned off, or the first page is fetched again
 * (e.g. the one fetch right after pausing): pages loaded below an older copy of it could leave a gap.
 * `load_page(before)` must return the page of requests older than `before`.
 */
export function use_older_pages(load_page, first_page, key, enabled) {
    const [pages, set_pages] = useState([]);
    const [loading, set_loading] = useState(false);
    const [error, set_error] = useState(null);
    // Bumped on every reset, so a page that arrives after the filters changed is thrown away.
    const generation = useRef(0);
    // A ref, not state: two quick calls in the same render must not both start a request.
    const in_flight = useRef(false);

    useEffect(() => {
        generation.current += 1;
        in_flight.current = false;
        set_pages([]);
        set_loading(false);
        set_error(null);
    }, [key, enabled, first_page]);

    const last = pages.at(-1) ?? first_page;
    const next_before = last?.nextBefore ?? null;
    const has_more = enabled && next_before != null;

    const load_more = async () => {
        if (!has_more || in_flight.current) return;
        const started = generation.current;
        in_flight.current = true;
        set_loading(true);
        set_error(null);
        try {
            const page = await load_page(next_before);
            if (started === generation.current)
                set_pages((previous) => [...previous, page]);
        } catch (failure) {
            if (started === generation.current) set_error(failure.message);
        } finally {
            if (started === generation.current) {
                in_flight.current = false;
                set_loading(false);
            }
        }
    };

    return {
        traces: pages.flatMap((page) => page.traces),
        has_more,
        loading,
        error,
        load_more,
    };
}

/** The part of the URL after #, e.g. "/requests/4c9326bb". Hash routing needs no server-side setup. */
export function use_hash_path() {
    const read_path = () =>
        window.location.hash.replace(/^#/, "") || "/requests";
    const [path, set_path] = useState(read_path);

    useEffect(() => {
        const on_change = () => set_path(read_path());
        window.addEventListener("hashchange", on_change);
        return () => window.removeEventListener("hashchange", on_change);
    }, []);

    const navigate = (next) => {
        window.location.hash = next;
    };
    return [path, navigate];
}
