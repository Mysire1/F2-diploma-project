export interface PollOptions {
  intervalMs: number;
  timeoutMs: number;
  sleep?: (ms: number) => Promise<void>;
  now?: () => number;
  cancelled?: () => boolean;
}

export type PollOutcome<T> = { kind: 'done'; value: T } | { kind: 'timeout'; value: T | null };

const defaultSleep = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms));

export async function pollUntil<T>(
  load: () => Promise<T>,
  isFinal: (value: T) => boolean,
  onUpdate: (value: T) => void,
  options: PollOptions,
): Promise<PollOutcome<T>> {
  const sleep = options.sleep ?? defaultSleep;
  const now = options.now ?? Date.now;
  const deadline = now() + options.timeoutMs;
  let last: T | null = null;
  while (!options.cancelled?.()) {
    last = await load();
    onUpdate(last);
    if (isFinal(last)) {
      return { kind: 'done', value: last };
    }
    if (now() + options.intervalMs > deadline) {
      break;
    }
    await sleep(options.intervalMs);
  }
  return { kind: 'timeout', value: last };
}
