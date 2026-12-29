import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { cmmsApi } from '../api/client';
import type { AssetDto, WorkOrderDto } from '../api/types';
import { WorkOrdersView } from './WorkOrdersView';

const ASSET: AssetDto = {
  id: 'a-1',
  tenantId: 't-1',
  code: 'PRESS-01',
  name: 'Hydraulic Press 1',
  criticality: 'A',
  status: 'OPERATIONAL',
  createdAt: '2026-01-01T00:00:00Z',
  version: 0,
};

const WO: WorkOrderDto = {
  id: 'wo-1',
  tenantId: 't-1',
  number: 'WO-000001',
  assetId: 'a-1',
  type: 'CORRECTIVE',
  title: 'Hydraulic seal leak',
  priority: 'HIGH',
  status: 'REQUESTED',
  downtimeMin: 0,
  createdAt: '2026-01-01T00:00:00Z',
  version: 0,
};

describe('WorkOrdersView & Detail Drawer', () => {
  it('creates work orders, transitions state, manages checklist tasks, presigns attachment and decides G2 suggestion', async () => {
    const onRefresh = vi.fn().mockResolvedValue(undefined);
    const onError = vi.fn();

    vi.spyOn(cmmsApi, 'createWorkOrder').mockResolvedValue(WO);
    vi.spyOn(cmmsApi, 'transitionWorkOrder').mockResolvedValue({ ...WO, status: 'APPROVED' });
    vi.spyOn(cmmsApi, 'listWorkOrderEvents').mockResolvedValue([
      { id: 'e-1', workOrderId: 'wo-1', toStatus: 'REQUESTED', actor: 'planner', at: '2026-01-01T00:00:00Z' },
    ]);
    vi.spyOn(cmmsApi, 'listWorkOrderTasks').mockResolvedValue([
      { id: 'tk-1', workOrderId: 'wo-1', seq: 1, description: 'Lock out power', done: false },
    ]);
    vi.spyOn(cmmsApi, 'listSuggestions').mockResolvedValue([
      {
        id: 'sug-1',
        workOrderId: 'wo-1',
        source: 'G2-ASSISTANT',
        modelVersion: 'g2-2026',
        payload: { recommendedPart: 'SEAL-45' },
        status: 'PENDING',
        createdAt: '2026-01-01T00:00:00Z',
      },
    ]);
    vi.spyOn(cmmsApi, 'listWorkOrderAttachments').mockResolvedValue([]);
    const addTaskSpy = vi.spyOn(cmmsApi, 'addWorkOrderTask').mockResolvedValue({
      id: 'tk-2',
      workOrderId: 'wo-1',
      seq: 2,
      description: 'Inspect O-ring',
      done: false,
    });
    const toggleSpy = vi.spyOn(cmmsApi, 'toggleWorkOrderTask').mockResolvedValue({
      id: 'tk-1',
      workOrderId: 'wo-1',
      seq: 1,
      description: 'Lock out power',
      done: true,
      doneBy: 'tech-1',
    });
    const decideSpy = vi.spyOn(cmmsApi, 'decideSuggestion').mockResolvedValue({
      id: 'sug-1',
      workOrderId: 'wo-1',
      source: 'G2-ASSISTANT',
      modelVersion: 'g2-2026',
      payload: {},
      status: 'ACCEPTED',
      createdAt: '2026-01-01T00:00:00Z',
    });
    const presignSpy = vi.spyOn(cmmsApi, 'presignAttachment').mockResolvedValue({
      id: 'att-1',
      workOrderId: 'wo-1',
      fileName: 'inspection-WO-000001.jpg',
      contentType: 'image/jpeg',
      sizeBytes: 245760,
      s3Key: 'tenants/t-1/work-orders/wo-1/att-1.jpg',
      presignedPutUrl: 'https://s3.example/put',
      uploadedBy: 'admin',
      createdAt: '2026-01-01T00:00:00Z',
    });

    render(<WorkOrdersView assets={[ASSET]} workOrders={[WO]} onRefresh={onRefresh} onError={onError} />);

    // Create a work order
    fireEvent.change(screen.getByLabelText('Asset'), { target: { value: 'a-1' } });
    fireEvent.change(screen.getByPlaceholderText('Failure description'), { target: { value: 'Pump vibration' } });
    fireEvent.click(screen.getByText('Create Work Order'));
    await waitFor(() => expect(onRefresh).toHaveBeenCalled());

    // Open detail drawer
    fireEvent.click(screen.getByText('Inspect'));
    await waitFor(() => expect(screen.getByTestId('wo-detail-drawer')).toBeTruthy());
    expect(screen.getByText(/G2-ASSISTANT/)).toBeTruthy();

    // Add checklist task & toggle existing task
    fireEvent.change(screen.getByPlaceholderText('Add checklist step'), { target: { value: 'Inspect O-ring' } });
    fireEvent.click(screen.getByText('Add Step'));
    await waitFor(() => expect(addTaskSpy).toHaveBeenCalledWith('wo-1', 'Inspect O-ring'));

    fireEvent.click(screen.getByRole('checkbox'));
    await waitFor(() => expect(toggleSpy).toHaveBeenCalledWith('wo-1', 'tk-1', true));

    // Accept G2 AI suggestion & presign attachment
    fireEvent.click(screen.getByText('Accept'));
    await waitFor(() => expect(decideSpy).toHaveBeenCalledWith('sug-1', 'ACCEPTED'));

    fireEvent.click(screen.getByText('Request Presigned Photo Upload'));
    await waitFor(() => expect(presignSpy).toHaveBeenCalled());

    // Transition WO
    fireEvent.click(screen.getByText('→ APPROVED'));
    await waitFor(() => expect(cmmsApi.transitionWorkOrder).toHaveBeenCalled());
  });
});
