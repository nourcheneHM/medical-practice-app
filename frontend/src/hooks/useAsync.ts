import { useCallback, useEffect, useRef, useState, type DependencyList } from "react";
import { ApiError } from "../services/http";

/** Loads data for a page: { data, error, loading, reload }. Ignores answers that arrive after the page changed. */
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
      .catch((e) => current === run.current && setError(e instanceof ApiError ? e : new ApiError(0, "ERROR", String(e))))
      .finally(() => current === run.current && setLoading(false));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, deps);

  useEffect(() => {
    reload();
  }, [reload]);

  return { data, error, loading, reload, setData };
}

export function useDocumentTitle(title: string) {
  useEffect(() => {
    document.title = `${title} · CabinetCare`;
  }, [title]);
}
