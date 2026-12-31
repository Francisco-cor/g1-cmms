import { describe, expect, it, vi } from 'vitest';
import { OfflineSyncQueue } from './offlineQueue';

describe('OfflineSyncQueue (F5 PWA)', () => {
  it('queues work order closures & meter readings and flushes with Idempotency-Key', async () => {
    window.localStorage.clear();
    const queue = new OfflineSyncQueue(window.localStorage);

    const woItem = queue.enqueueWorkOrderClose('wo-123', 40, 'Replaced belt');
    const meterItem = queue.enqueueMeterReading('m-456', 1250.5);
    expect(queue.list()).toHaveLength(2);

    const mockFetch = vi.fn().mockResolvedValue({ ok: true, status: 200 });
    const result = await queue.flush(mockFetch as unknown as typeof fetch);

    expect(result.synced).toBe(2);
    expect(result.conflicts).toHaveLength(0);
    expect(result.remaining).toBe(0);
    expect(mockFetch).toHaveBeenCalledTimes(2);
    expect(mockFetch.mock.calls[0][1].headers['Idempotency-Key']).toBe(woItem.idempotencyKey);
    expect(mockFetch.mock.calls[1][1].headers['Idempotency-Key']).toBe(meterItem.idempotencyKey);
  });

  it('retains items on network failure and isolates 409 state conflicts', async () => {
    window.localStorage.clear();
    const queue = new OfflineSyncQueue(window.localStorage);
    queue.enqueueWorkOrderClose('wo-conflict', 15, 'Already closed remotely');
    queue.enqueueMeterReading('m-retry', 500);

    const mockFetch = vi
      .fn()
      .mockResolvedValueOnce({ ok: false, status: 409 })
      .mockRejectedValueOnce(new Error('Offline'));

    const res = await queue.flush(mockFetch as unknown as typeof fetch);
    expect(res.synced).toBe(0);
    expect(res.conflicts).toHaveLength(1);
    expect(res.conflicts[0].status).toBe(409);
    expect(res.remaining).toBe(1);
    expect(res.authRequired).toBe(false);
    expect(queue.list()).toHaveLength(1);
  });

  it('sends X-XSRF-TOKEN header from cookie and stops cleanly on 401/403 without losing queued items', async () => {
    window.localStorage.clear();
    document.cookie = 'XSRF-TOKEN=csrf-abc-123';
    const queue = new OfflineSyncQueue(window.localStorage);
    queue.enqueueWorkOrderClose('wo-csrf-1', 10, 'Fix');
    queue.enqueueMeterReading('m-csrf-2', 999);

    const mockFetch = vi.fn().mockResolvedValueOnce({ ok: false, status: 403 });
    const res = await queue.flush(mockFetch as unknown as typeof fetch);

    expect(mockFetch).toHaveBeenCalledTimes(1);
    expect(mockFetch.mock.calls[0][1].headers['X-XSRF-TOKEN']).toBe('csrf-abc-123');
    expect(res.authRequired).toBe(true);
    expect(res.synced).toBe(0);
    expect(res.remaining).toBe(2);
    expect(queue.list()).toHaveLength(2);
  });
});
