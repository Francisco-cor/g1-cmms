/**
 * F5 Offline Technician Queue (strictly scoped to closing work orders and recording meter readings).
 * Each queued mutation carries a deterministic Idempotency-Key so retries on reconnect never duplicate writes.
 */
export type OfflineMutation =
  | {
      idempotencyKey: string;
      kind: 'CLOSE_WORK_ORDER';
      workOrderId: string;
      downtimeMin: number;
      note: string;
      queuedAt: string;
    }
  | {
      idempotencyKey: string;
      kind: 'METER_READING';
      meterId: string;
      value: number;
      readAt: string;
      queuedAt: string;
    };

export interface FlushResult {
  synced: number;
  conflicts: Array<{ item: OfflineMutation; status: number; message: string }>;
  remaining: number;
}

const STORAGE_KEY = 'g1_cmms_offline_queue_v1';

export class OfflineSyncQueue {
  private readonly store: Storage;

  constructor(store?: Storage) {
    this.store = store ?? window.localStorage;
  }

  list(): OfflineMutation[] {
    const raw = this.store.getItem(STORAGE_KEY);
    if (!raw) return [];
    try {
      return JSON.parse(raw) as OfflineMutation[];
    } catch {
      return [];
    }
  }

  enqueueWorkOrderClose(workOrderId: string, downtimeMin: number, note: string): OfflineMutation {
    const item: OfflineMutation = {
      idempotencyKey: `wo-close-${workOrderId}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
      kind: 'CLOSE_WORK_ORDER',
      workOrderId,
      downtimeMin,
      note,
      queuedAt: new Date().toISOString(),
    };
    this.save([...this.list(), item]);
    return item;
  }

  enqueueMeterReading(meterId: string, value: number): OfflineMutation {
    const now = new Date().toISOString();
    const item: OfflineMutation = {
      idempotencyKey: `meter-${meterId}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
      kind: 'METER_READING',
      meterId,
      value,
      readAt: now,
      queuedAt: now,
    };
    this.save([...this.list(), item]);
    return item;
  }

  async flush(fetcher: typeof fetch = fetch): Promise<FlushResult> {
    const pending = this.list();
    const remaining: OfflineMutation[] = [];
    const conflicts: FlushResult['conflicts'] = [];
    let synced = 0;

    for (const item of pending) {
      try {
        const url =
          item.kind === 'CLOSE_WORK_ORDER'
            ? `/api/v1/work-orders/${item.workOrderId}/transitions`
            : `/api/v1/meters/${item.meterId}/readings`;
        const payload =
          item.kind === 'CLOSE_WORK_ORDER'
            ? { to: 'COMPLETED', downtimeMin: item.downtimeMin, note: item.note }
            : { value: item.value, readAt: item.readAt };

        const res = await fetcher(url, {
          method: 'POST',
          credentials: 'include',
          headers: {
            'Content-Type': 'application/json',
            'Idempotency-Key': item.idempotencyKey,
          },
          body: JSON.stringify(payload),
        });

        if (res.ok) {
          synced++;
        } else if (res.status === 409 || res.status === 422) {
          conflicts.push({ item, status: res.status, message: `Server rejected item with HTTP ${res.status}` });
        } else {
          // Transient 5xx / network error: keep queued for retry
          remaining.push(item);
        }
      } catch {
        remaining.push(item);
      }
    }

    this.save(remaining);
    return { synced, conflicts, remaining: remaining.length };
  }

  private save(items: OfflineMutation[]) {
    this.store.setItem(STORAGE_KEY, JSON.stringify(items));
  }
}
