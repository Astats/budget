import type { components } from './schema';

export type Problem = components['schemas']['Problem'];
export type FieldError = components['schemas']['FieldError'];

/**
 * A failed API call. `code` is the stable, translatable error code from the problem details
 * (BUILD_PLAN AD12); responses without problem+json get `http-<status>`.
 */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly problem: Problem | undefined;

  constructor(status: number, problem?: Problem) {
    super(problem?.title ?? `HTTP ${String(status)}`);
    this.name = 'ApiError';
    this.status = status;
    this.code = problem?.code ?? `http-${String(status)}`;
    this.problem = problem;
  }

  get fieldErrors(): readonly FieldError[] {
    return this.problem?.errors ?? [];
  }
}

const PROBLEM_JSON = /^application\/problem\+json\b/i;

function isProblem(value: unknown): value is Problem {
  if (typeof value !== 'object' || value === null) return false;
  const candidate = value as Record<string, unknown>;
  return typeof candidate.code === 'string' && typeof candidate.status === 'number';
}

/** Builds an ApiError from a non-2xx response, reading problem+json when the server sent it. */
export async function toApiError(response: Response): Promise<ApiError> {
  if (PROBLEM_JSON.test(response.headers.get('Content-Type') ?? '')) {
    try {
      const body: unknown = await response.clone().json();
      if (isProblem(body)) return new ApiError(response.status, body);
    } catch {
      // Malformed problem body: fall through to the generic error.
    }
  }
  return new ApiError(response.status);
}
