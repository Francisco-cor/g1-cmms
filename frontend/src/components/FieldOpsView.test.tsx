import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { cmmsApi } from '../api/client';
import { FieldOpsView } from './FieldOpsView';

describe('FieldOpsView (Offline PWA + CSV Bulk Import)', () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  it('queues offline closure, syncs on demand, and runs CSV onboarding with row error report', async () => {
    const onRefresh = vi.fn().mockResolvedValue(undefined);
    const onError = vi.fn();
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true, status: 200 }));
    vi.spyOn(cmmsApi, 'importAssetsCsv').mockResolvedValue({
      imported: 2,
      failed: 1,
      rowErrors: [{ row: 3, key: 'BAD-1', error: 'criticality must be A, B, or C' }],
    });

    render(<FieldOpsView onRefresh={onRefresh} onError={onError} />);

    fireEvent.change(screen.getByPlaceholderText('Work Order ID'), { target: { value: 'wo-offline-1' } });
    fireEvent.change(screen.getByPlaceholderText('Closure note'), { target: { value: 'Done on floor' } });
    fireEvent.click(screen.getByText('Queue Offline Close'));
    expect(screen.getByText('Pending Items: 1')).toBeTruthy();

    fireEvent.click(screen.getByText('Sync Now'));
    await waitFor(() => expect(screen.getByTestId('sync-summary').textContent).toContain('Synced: 1'));

    fireEvent.click(screen.getByText('Import CSV'));
    await waitFor(() => expect(screen.getByTestId('csv-report').textContent).toContain('Imported: 2'));
    expect(screen.getByText(/Row 3 \(BAD-1\)/)).toBeTruthy();
  });
});
