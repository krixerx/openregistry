/** Client for `GET /api/statistics`; the backend answers only the `statistics-viewer` role. */

import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';

export interface StatusCounts {
  started: number;
  completed: number;
  inProgress: number;
  failed: number;
  cancelled: number;
}

/**
 * Approved and rejected split the completed cases. Touchless ones needed no back-office task; in
 * returned ones the applicant did a task again.
 */
export interface Outcomes {
  approved: number;
  rejected: number;
  returned: number;
  touchless: number;
  reachedBackOffice: number;
  avgLeadTimeMs: number | null;
}

export interface PathCounts {
  approved: number;
  rejected: number;
  inProgress: number;
  failed: number;
  cancelled: number;
}

/** As a team; there are no figures per person. */
export interface BackOffice {
  done: number;
  waiting: number;
  avgTaskMs: number | null;
  oldestWaitingSince: string | null;
}

export interface ServiceOption {
  key: string;
  name: string;
}

export interface TaskOption {
  /** `<processDefinitionKey>:<activityId>`. */
  id: string;
  serviceKey: string;
  name: string;
}

export interface TaskStats extends TaskOption {
  completed: number;
  waiting: number;
  avgDurationMs: number | null;
}

export interface Failure {
  time: string | null;
  serviceKey: string;
  serviceName: string;
  processInstanceId: string;
  businessKey: string | null;
  task: string | null;
  type: string | null;
  message: string | null;
}

export interface StatisticsReport {
  from: string;
  to: string;
  zone: string;
  truncated: boolean;
  totals: StatusCounts;
  outcomes: Outcomes;
  services: ServiceOption[];
  tasks: TaskOption[];
  perService: { key: string; name: string; counts: StatusCounts; outcomes: Outcomes }[];
  perDay: { date: string; counts: StatusCounts; outcomes: Outcomes }[];
  flow: { backOffice: PathCounts; direct: PathCounts };
  backOffice: BackOffice;
  taskStats: TaskStats[];
  failures: Failure[];
}

export interface StatisticsFilter {
  /** Whole days in `zone`, YYYY-MM-DD, both included. */
  from: string;
  to: string;
  zone: string;
  services: string[];
  tasks: string[];
}

export class StatisticsApiError extends ApiError {}

export async function fetchStatistics(filter: StatisticsFilter): Promise<StatisticsReport> {
  const params = new URLSearchParams({ from: filter.from, to: filter.to, zone: filter.zone });
  filter.services.forEach((s) => params.append('service', s));
  filter.tasks.forEach((t) => params.append('task', t));
  const token = keycloak.authenticated ? await ensureFreshToken() : null;
  const res = await call(StatisticsApiError, `/api/statistics?${params.toString()}`, {
    cache: 'no-store',
    headers: token ? { Authorization: `Bearer ${token}` } : {},
  });
  return (await res.json()) as StatisticsReport;
}
