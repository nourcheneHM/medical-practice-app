import { useCallback, useEffect, useRef, useState, type DependencyList } from "react";
import { ApiError } from "../services/http";

/** Loads data for a page: { data, error, loading, reload }. Ignores answers that arrive after the inputs changed. */
export function useAsync<T>(load: () => Promise<T>, deps: DependencyList) {
  const [data, setData] = useState<T | undefined>(undefined);
  const [error, setError] = useState<ApiError | null>(null);
  const [loading, setLoading] = useState(true);
  const run = useRef(0);

  const reload = useCallback(() => {
    const current = ++run.current;
    setLoading(true);
    setError(null);
    load()
      .then((d) => current === run.current && setData(d))
      .catch((e) => current === run.current && setError(e instanceof ApiError ? e : new ApiError(0, "INTERNAL_ERROR", String(e))))
      .finally(() => current === run.current && setLoading(false));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, deps);

  useEffect(() => {
    reload();
  }, [reload]);

  return { data, error, loading, reload, setData };
}

/** A paged list (Page or audit page): keeps the page number and resets it to 0 when the filters change. */
export function usePaged<T>(load: (page: number) => Promise<T>, deps: DependencyList) {
  const [page, setPage] = useState(0);
  const key = JSON.stringify(deps);
  const last = useRef(key);
  if (last.current !== key) {
    last.current = key;
    if (page !== 0) setPage(0);
  }
  const state = useAsync(() => load(page), [page, key]);
  return { ...state, page, setPage };
}

export function useDocumentTitle(title: string) {
  useEffect(() => {
    document.title = `${title} · CabinetCare`;
  }, [title]);
}

/** Re-renders every `ms` milliseconds (e.g. to hide a cancel button when the 24-hour limit passes). */
export function useNow(ms = 60_000): number {
  const [now, setNow] = useState(Date.now());
  useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), ms);
    return () => clearInterval(t);
  }, [ms]);
  return now;
}
