import type {
  AssetDto,
  Criticality,
  CursorPage,
  HoldReason,
  KpiReportDto,
  PartDto,
  PmPlanDto,
  ProblemDetail,
  WorkOrderDto,
  WorkOrderStatus,
  WorkOrderType,
} from './types';

export class ApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly problem?: ProblemDetail,
  ) {
    super(problem?.detail || problem?.title || `HTTP ${status}`);
  }
}

function readCsrfToken(): string | undefined {
  if (typeof document === 'undefined') return undefined;
  const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
  return match ? decodeURIComponent(match[1]) : undefined;
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const method = (init?.method ?? 'GET').toUpperCase();
  const csrfToken = method !== 'GET' && method !== 'HEAD' ? readCsrfToken() : undefined;
  const res = await fetch(`/api/v1${path}`, {
    credentials: 'include',
    headers: {
      'Content-Type': 'application/json',
      ...(csrfToken ? { 'X-XSRF-TOKEN': csrfToken } : {}),
      ...(init?.headers ?? {}),
    },
    ...init,
  });
  if (!res.ok) {
    let problem: ProblemDetail | undefined;
    try {
      problem = (await res.json()) as ProblemDetail;
    } catch {
      // ignore non-JSON error
    }
    throw new ApiError(res.status, problem);
  }
  if (res.status === 204) {
    return undefined as T;
  }
  return (await res.json()) as T;
}

export const cmmsApi = {
  listAssets: (cursor?: string) =>
    request<CursorPage<AssetDto>>(`/assets?limit=50${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ''}`),
  createAsset: (body: { code: string; name: string; criticality: Criticality; parentId?: string }) =>
    request<AssetDto>('/assets', { method: 'POST', body: JSON.stringify(body) }),
  listWorkOrders: () => request<WorkOrderDto[]>('/work-orders'),
  createWorkOrder: (body: { assetId: string; type: WorkOrderType; title: string; priority: string }) =>
    request<WorkOrderDto>('/work-orders', { method: 'POST', body: JSON.stringify(body) }),
  transitionWorkOrder: (
    id: string,
    body: { to: WorkOrderStatus; holdReason?: HoldReason; note?: string; downtimeMin?: number },
    idempotencyKey?: string,
  ) =>
    request<WorkOrderDto>(`/work-orders/${id}/transitions`, {
      method: 'POST',
      headers: idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : undefined,
      body: JSON.stringify(body),
    }),
  listParts: () => request<PartDto[]>('/parts'),
  createPart: (body: { sku: string; name: string; unit: string; reorderPoint: number }) =>
    request<PartDto>('/parts', { method: 'POST', body: JSON.stringify(body) }),
  listPmPlans: () => request<PmPlanDto[]>('/pm-plans'),
  getKpis: () => request<KpiReportDto>('/reports/kpis'),
};
