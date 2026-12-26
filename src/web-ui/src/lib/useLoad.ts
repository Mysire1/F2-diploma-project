import { useCallback, useEffect, useState } from 'react';
import { describeError } from './api';

export interface Loaded<T> {
  data: T | null;
  error: string | null;
  loaded: boolean;
  reload: () => void;
}

export function useLoad<T>(load: () => Promise<T>, deps: unknown[]): Loaded<T> {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loaded, setLoaded] = useState(false);
  const [version, setVersion] = useState(0);
  const reload = useCallback(() => setVersion((v) => v + 1), []);

  useEffect(() => {
    let active = true;
    load()
      .then((value) => {
        if (active) {
          setData(value);
          setError(null);
          setLoaded(true);
        }
      })
      .catch((e: unknown) => {
        if (active) {
          setError(describeError(e));
        }
      });
    return () => {
      active = false;
    };
  }, [...deps, version]);

  return { data, error, loaded, reload };
}
