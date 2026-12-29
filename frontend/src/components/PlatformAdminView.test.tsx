import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { cmmsApi } from '../api/client';
import { PlatformAdminView } from './PlatformAdminView';

describe('PlatformAdminView (KPIs, Metering, Flags, Export & Audit)', () => {
  it('renders KPIs, ISO 14224 failure modes, metering unit cost, flags, audit log and triggers JSON export', async () => {
    const onError = vi.fn();
    vi.spyOn(cmmsApi, 'exportTenantData').mockResolvedValue({ assets: [], workOrders: [], parts: [] });

    render(
      <PlatformAdminView
        kpis={{
          from: '2026-01-01T00:00:00Z',
          to: '2026-01-31T00:00:00Z',
          mttrMinutes: 42.5,
          mtbfHours: 168,
          pmCompliancePercent: 96,
          openBacklogCount: 4,
          backlogByStatus: { SCHEDULED: 4 },
          failuresByMode: [{ code: 'FM-LEAK', name: 'Hydraulic Leak', count: 3, avgDowntimeMin: 45 }],
        }}
        usage={{
          tenantId: 't-1',
          workOrdersThisMonth: 12,
          aiSuggestionsThisMonth: 5,
          storageMbUsed: 10,
          maxWorkOrdersMonth: 1000,
          maxAiCallsMonth: 500,
          estimatedMonthlyUnitCostUsd: 2.55,
          featureFlags: { ai_suggestions_enabled: true, silo_routing_enabled: false },
        }}
        auditLog={[
          {
            id: 'au-1',
            actor: 'planner-1',
            action: 'TRANSITION',
            entity: 'work_order',
            entityId: 'wo-1',
            at: '2026-01-02T00:00:00Z',
            diffJson: '{}',
          },
        ]}
        onError={onError}
      />,
    );

    expect(screen.getByText('42.5 min')).toBeTruthy();
    expect(screen.getByText('FM-LEAK')).toBeTruthy();
    expect(screen.getByText('$2.55 USD')).toBeTruthy();
    expect(screen.getByText('ai_suggestions_enabled: ON')).toBeTruthy();
    expect(screen.getByText(/TRANSITION/)).toBeTruthy();

    fireEvent.click(screen.getByText('Export Tenant JSON'));
    await waitFor(() => expect(screen.getByTestId('export-status').textContent).toContain('3 sections'));
  });
});
