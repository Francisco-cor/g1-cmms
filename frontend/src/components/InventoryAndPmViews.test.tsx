import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { cmmsApi } from '../api/client';
import { InventoryView } from './InventoryView';
import { PreventiveView } from './PreventiveView';

describe('InventoryView & PreventiveView', () => {
  it('adds spare parts and inspects movement ledger', async () => {
    const onRefresh = vi.fn().mockResolvedValue(undefined);
    const onError = vi.fn();
    const createPartSpy = vi.spyOn(cmmsApi, 'createPart').mockResolvedValue({
      id: 'p-1',
      tenantId: 't-1',
      sku: 'BRG-6205',
      name: 'Bearing',
      unit: 'EA',
      reorderPoint: 5,
      createdAt: '2026-01-01T00:00:00Z',
    });
    vi.spyOn(cmmsApi, 'listPartMovements').mockResolvedValue([
      { id: 'mv-1', partId: 'p-1', locationId: 'l-1', qty: 10, reason: 'RECEIPT', actor: 'clerk', at: '2026-01-01T00:00:00Z' },
    ]);

    render(
      <InventoryView
        parts={[
          { id: 'p-1', tenantId: 't-1', sku: 'BRG-6205', name: 'Bearing', unit: 'EA', reorderPoint: 5, createdAt: '2026-01-01T00:00:00Z' },
        ]}
        onRefresh={onRefresh}
        onError={onError}
      />,
    );

    fireEvent.change(screen.getByPlaceholderText('SKU'), { target: { value: 'SEAL-10' } });
    fireEvent.change(screen.getByPlaceholderText('Part name'), { target: { value: 'Seal' } });
    fireEvent.click(screen.getByText('Add Part'));
    await waitFor(() => expect(createPartSpy).toHaveBeenCalled());

    fireEvent.click(screen.getByText('View Ledger'));
    await waitFor(() => expect(screen.getByText(/RECEIPT/)).toBeTruthy());
  });

  it('pauses PM plan and triggers due work order generation', async () => {
    const onRefresh = vi.fn().mockResolvedValue(undefined);
    const onError = vi.fn();
    const patchSpy = vi.spyOn(cmmsApi, 'patchPmPlan').mockResolvedValue({
      id: 'pm-1',
      tenantId: 't-1',
      assetId: 'a-1',
      name: 'Monthly Check',
      triggerType: 'CALENDAR',
      rrule: 'FREQ=MONTHLY;INTERVAL=1',
      leadDays: 7,
      taskTemplate: [],
      active: false,
    });
    vi.spyOn(cmmsApi, 'generateDuePm').mockResolvedValue([]);

    render(
      <PreventiveView
        pmPlans={[
          {
            id: 'pm-1',
            tenantId: 't-1',
            assetId: 'a-1',
            name: 'Monthly Check',
            triggerType: 'CALENDAR',
            rrule: 'FREQ=MONTHLY;INTERVAL=1',
            leadDays: 7,
            taskTemplate: [],
            active: true,
          },
        ]}
        onRefresh={onRefresh}
        onError={onError}
      />,
    );

    fireEvent.click(screen.getByText('Pause'));
    await waitFor(() => expect(patchSpy).toHaveBeenCalledWith('pm-1', { active: false }));

    fireEvent.click(screen.getByText('Generate Due WOs'));
    await waitFor(() => expect(screen.getByText(/Generated 0 preventive/)).toBeTruthy());
  });
});
