import type {
  AssetDto,
  AssetModelDto,
  AuditLogEntryDto,
  AuthMeDto,
  Criticality,
  CsvImportReport,
  CursorPage,
  HoldReason,
  KpiReportDto,
  PartDto,
  PmPlanDto,
  ProblemDetail,
  SiteDto,
  StockMovementDto,
  SuggestionDto,
  TenantUsageSummary,
  WorkOrderAttachmentDto,
  WorkOrderDto,
  WorkOrderEventDto,
  WorkOrderStatus,
  WorkOrderTaskDto,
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

export function readCsrfToken(): string | undefined {
  if (typeof document === 'undefined') return undefined;
  const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
  return match ? decodeURIComponent(match[1]) : undefined;
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const method = (init?.method ?? 'GET').toUpperCase();
  const csrfToken = method !== 'GET' && method !== 'HEAD' ? readCsrfToken() : undefined;
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    ...(csrfToken ? { 'X-XSRF-TOKEN': csrfToken } : {}),
    ...((init?.headers as Record<string, string> | undefined) ?? {}),
  };
  const res = await fetch(`/api/v1${path}`, {
    credentials: 'include',
    ...init,
    headers,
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
  const ct = res.headers?.get?.('content-type') ?? 'application/json';
  if (ct.includes('svg') || ct.includes('text/plain')) {
    return (await res.text()) as T;
  }
  return (await res.json()) as T;
}

export const cmmsApi = {
  // BFF Session Identity
  getAuthMe: () => request<AuthMeDto>('/auth/me'),

  // Assets, Sites, Models & QR
  listSites: () => request<SiteDto[]>('/sites'),
  createSite: (name: string) => request<SiteDto>('/sites', { method: 'POST', body: JSON.stringify({ name }) }),
  listAssetModels: () => request<AssetModelDto[]>('/asset-models'),
  createAssetModel: (manufacturer: string, model: string) =>
    request<AssetModelDto>('/asset-models', { method: 'POST', body: JSON.stringify({ manufacturer, model }) }),
  listAssets: (cursor?: string) =>
    request<CursorPage<AssetDto>>(`/assets?limit=50${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ''}`),
  createAsset: (body: { code: string; name: string; criticality: Criticality; parentId?: string; siteId?: string }) =>
    request<AssetDto>('/assets', { method: 'POST', body: JSON.stringify(body) }),
  getAssetQrSvg: (id: string) => request<string>(`/assets/${id}/qr`, { headers: { Accept: 'image/svg+xml' } }),

  // Work Orders, Tasks, Events, Attachments & G2 Suggestions
  listWorkOrders: (status?: WorkOrderStatus) =>
    request<WorkOrderDto[]>(`/work-orders${status ? `?status=${status}` : ''}`),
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
  listWorkOrderEvents: (id: string) => request<WorkOrderEventDto[]>(`/work-orders/${id}/events`),
  listWorkOrderTasks: (id: string) => request<WorkOrderTaskDto[]>(`/work-orders/${id}/tasks`),
  addWorkOrderTask: (id: string, description: string) =>
    request<WorkOrderTaskDto>(`/work-orders/${id}/tasks`, { method: 'POST', body: JSON.stringify({ description }) }),
  toggleWorkOrderTask: (id: string, taskId: string, done: boolean) =>
    request<WorkOrderTaskDto>(`/work-orders/${id}/tasks/${taskId}`, {
      method: 'PATCH',
      body: JSON.stringify({ done }),
    }),
  listWorkOrderAttachments: (id: string) => request<WorkOrderAttachmentDto[]>(`/work-orders/${id}/attachments`),
  presignAttachment: (id: string, body: { fileName: string; contentType: string; sizeBytes: number }) =>
    request<WorkOrderAttachmentDto>(`/work-orders/${id}/attachments/presign`, {
      method: 'POST',
      body: JSON.stringify(body),
    }),
  listSuggestions: (workOrderId: string) => request<SuggestionDto[]>(`/work-orders/${workOrderId}/suggestions`),
  decideSuggestion: (id: string, decision: 'ACCEPTED' | 'REJECTED') =>
    request<SuggestionDto>(`/suggestions/${id}/decision`, { method: 'POST', body: JSON.stringify({ decision }) }),

  // Inventory & PM
  listParts: () => request<PartDto[]>('/parts'),
  createPart: (body: { sku: string; name: string; unit: string; reorderPoint: number }) =>
    request<PartDto>('/parts', { method: 'POST', body: JSON.stringify(body) }),
  listPartMovements: (partId: string) => request<StockMovementDto[]>(`/parts/${partId}/movements`),
  listPmPlans: () => request<PmPlanDto[]>('/pm-plans'),
  patchPmPlan: (id: string, body: { active?: boolean; leadDays?: number }) =>
    request<PmPlanDto>(`/pm-plans/${id}`, { method: 'PATCH', body: JSON.stringify(body) }),
  generateDuePm: () => request<WorkOrderDto[]>('/pm-plans/generate', { method: 'POST' }),

  // Pilot CSV, Export, KPIs, Metering & Audit
  importAssetsCsv: (csv: string) =>
    request<CsvImportReport>('/imports/assets', {
      method: 'POST',
      headers: { 'Content-Type': 'text/plain' },
      body: csv,
    }),
  importPartsCsv: (csv: string) =>
    request<CsvImportReport>('/imports/parts', {
      method: 'POST',
      headers: { 'Content-Type': 'text/plain' },
      body: csv,
    }),
  exportTenantData: () => request<Record<string, unknown>>('/tenant/export'),
  getKpis: () => request<KpiReportDto>('/reports/kpis'),
  getMeteringUsage: () => request<TenantUsageSummary>('/metering/usage'),
  listAuditLog: () => request<AuditLogEntryDto[]>('/audit-log?limit=25'),
};
