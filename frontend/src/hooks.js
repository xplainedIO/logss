import { useEffect, useRef, useState } from "react";

/**
 * Calls `load` now and then every `interval_ms` while the tab is visible. A new `key` starts again
 * (e.g. new filters). Pass interval_ms = 0 to load once. Returns { data, error, loading }.
 */
export function use_polling(load, key, interval_ms) {
    const [state, set_state] = useState({ loading: true });
    const load_ref = useRef(load);
    load_ref.current = load;

    useEffect(() => {
        let cancelled = false;
        let timer;
        let first = true;
        set_state((previous) => ({ ...previous, loading: true }));

        const schedule = () => {
            if (!cancelled && interval_ms > 0)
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
        tick();

        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
    }, [key, interval_ms]);

    return state;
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
