// Typed contracts aligned with openapi/openapi.yaml (v1)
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

export interface AssetDto {
  id: string;
  tenantId: string;
  siteId?: string | null;
  parentId?: string | null;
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

export interface PartDto {
  id: string;
  tenantId: string;
  sku: string;
  name: string;
  unit: string;
  reorderPoint: number;
  createdAt: string;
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

export interface ProblemDetail {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
}
