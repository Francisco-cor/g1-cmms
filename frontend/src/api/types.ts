// Typed contracts aligned with openapi/openapi.yaml (F1-F6 + E2)
export type Criticality = 'A' | 'B' | 'C';
export type WorkOrderType = 'CORRECTIVE' | 'PREVENTIVE' | 'INSPECTION';
export type WorkOrderStatus =
  | 'REQUESTED'
  | 'APPROVED'
  | 'SCHEDULED'
  | 'IN_PROGRESS'
  | 'ON_HOLD'
  | 'COMPLETED'
  | 'CLOSED'
  | 'CANCELLED';
export type HoldReason = 'PARTS' | 'ACCESS';
export type PartAction = 'RESERVE' | 'ISSUE' | 'RELEASE';
export type TriggerType = 'CALENDAR' | 'METER';

export interface SiteDto {
  id: string;
  tenantId: string;
  name: string;
  createdAt: string;
}

export interface AssetModelDto {
  id: string;
  tenantId: string;
  manufacturer: string;
  model: string;
  createdAt: string;
}

export interface AssetDto {
  id: string;
  tenantId: string;
  siteId?: string | null;
  parentId?: string | null;
  assetModelId?: string | null;
  code: string;
  name: string;
  serial?: string | null;
  criticality: Criticality;
  status: string;
  createdAt: string;
  version: number;
}

export interface CursorPage<T> {
  items: T[];
  nextCursor?: string | null;
  limit: number;
}

export interface WorkOrderDto {
  id: string;
  tenantId: string;
  number: string;
  assetId: string;
  type: WorkOrderType;
  title: string;
  description?: string | null;
  priority: string;
  status: WorkOrderStatus;
  holdReason?: HoldReason | null;
  assignedTo?: string | null;
  downtimeMin: number;
  createdAt: string;
  version: number;
}

export interface WorkOrderEventDto {
  id: string;
  workOrderId: string;
  fromStatus?: WorkOrderStatus | null;
  toStatus: WorkOrderStatus;
  actor: string;
  at: string;
  note?: string | null;
}

export interface WorkOrderTaskDto {
  id: string;
  workOrderId: string;
  seq: number;
  description: string;
  done: boolean;
  doneBy?: string | null;
  doneAt?: string | null;
}

export interface WorkOrderAttachmentDto {
  id: string;
  workOrderId: string;
  fileName: string;
  contentType: string;
  sizeBytes: number;
  s3Key: string;
  presignedPutUrl: string;
  uploadedBy: string;
  createdAt: string;
}

export interface SuggestionDto {
  id: string;
  workOrderId: string;
  source: string;
  modelVersion: string;
  payload: Record<string, unknown>;
  status: 'PENDING' | 'ACCEPTED' | 'REJECTED';
  decidedBy?: string | null;
  decidedAt?: string | null;
  createdAt: string;
}

export interface PartDto {
  id: string;
  tenantId: string;
  sku: string;
  name: string;
  unit: string;
  reorderPoint: number;
  createdAt: string;
}

export interface StockMovementDto {
  id: string;
  partId: string;
  locationId: string;
  qty: number;
  reason: string;
  workOrderId?: string | null;
  actor: string;
  at: string;
}

export interface PmPlanDto {
  id: string;
  tenantId: string;
  assetId: string;
  name: string;
  triggerType: TriggerType;
  rrule?: string | null;
  leadDays: number;
  taskTemplate: string[];
  nextDueAt?: string | null;
  active: boolean;
}

export interface KpiReportDto {
  from: string;
  to: string;
  mttrMinutes: number;
  mtbfHours: number;
  pmCompliancePercent: number;
  openBacklogCount: number;
  backlogByStatus: Record<string, number>;
  failuresByMode: Array<{ code: string; name: string; count: number; avgDowntimeMin: number }>;
}

export interface CsvImportReport {
  imported: number;
  failed: number;
  rowErrors: Array<{ row: number; key: string; error: string }>;
}

export interface TenantUsageSummary {
  tenantId: string;
  workOrdersThisMonth: number;
  aiSuggestionsThisMonth: number;
  storageMbUsed: number;
  maxWorkOrdersMonth: number;
  maxAiCallsMonth: number;
  estimatedMonthlyUnitCostUsd: number;
  featureFlags: Record<string, boolean>;
}

export interface AuditLogEntryDto {
  id: string;
  actor: string;
  action: string;
  entity: string;
  entityId: string;
  at: string;
  diffJson: string;
}

export interface AuthMeDto {
  authenticated: boolean;
  subject: string;
  tenantId: string;
  role: string;
}

export interface ProblemDetail {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
}
