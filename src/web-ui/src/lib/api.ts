export interface Problem {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  traceId?: string;
  errors?: Array<{ field: string; message: string }>;
}

export class ApiError extends Error {
  readonly status: number;
  readonly problem: Problem;

  constructor(status: number, problem: Problem) {
    super(problem.detail ?? problem.title ?? `HTTP ${status}`);
    this.status = status;
    this.problem = problem;
  }
}

export type TokenSource = () => string | null;

export interface RequestOptions {
  body?: unknown;
  idempotencyKey?: string;
}

export function newIdempotencyKey(): string {
  return crypto.randomUUID();
}

export class ApiClient {
  private readonly token: TokenSource;
  private readonly fetcher: typeof fetch;

  constructor(token: TokenSource, fetcher: typeof fetch = (input, init) => fetch(input, init)) {
    this.token = token;
    this.fetcher = fetcher;
  }

  async request<T>(method: string, path: string, options: RequestOptions = {}): Promise<T> {
    const headers: Record<string, string> = { Accept: 'application/json, application/problem+json' };
    const token = this.token();
    if (token) {
      headers.Authorization = `Bearer ${token}`;
    }
    if (options.idempotencyKey) {
      headers['Idempotency-Key'] = options.idempotencyKey;
    }
    let body: string | undefined;
    if (options.body !== undefined) {
      headers['Content-Type'] = 'application/json';
      body = JSON.stringify(options.body);
    }
    const response = await this.fetcher(path, { method, headers, body });
    const text = await response.text();
    const payload = text ? JSON.parse(text) : undefined;
    if (!response.ok) {
      throw new ApiError(response.status, (payload ?? {}) as Problem);
    }
    return payload as T;
  }

  get<T>(path: string): Promise<T> {
    return this.request<T>('GET', path);
  }
}

export async function optional<T>(request: Promise<T>, missing: number[] = [404]): Promise<T | null> {
  try {
    return await request;
  } catch (error) {
    if (error instanceof ApiError && missing.includes(error.status)) {
      return null;
    }
    throw error;
  }
}

export function describeError(error: unknown): string {
  if (error instanceof ApiError) {
    const fields = error.problem.errors?.map((e) => `${e.field}: ${e.message}`).join('; ');
    const base = error.problem.title ?? `Помилка ${error.status}`;
    return fields ? `${base} (${fields})` : error.problem.detail ? `${base}. ${error.problem.detail}` : base;
  }
  return error instanceof Error ? error.message : String(error);
}
