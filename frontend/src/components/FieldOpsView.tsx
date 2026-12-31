import { useState } from 'react';
import { cmmsApi } from '../api/client';
import type { CsvImportReport } from '../api/types';
import { OfflineSyncQueue, type FlushResult } from '../offline/offlineQueue';

interface Props {
  onRefresh: () => Promise<void>;
  onError: (msg: string) => void;
}

export function FieldOpsView({ onRefresh, onError }: Props) {
  const [queue] = useState(() => new OfflineSyncQueue());
  const [queuedItems, setQueuedItems] = useState(() => queue.list());
  const [woId, setWoId] = useState('');
  const [downtime, setDowntime] = useState(20);
  const [note, setNote] = useState('');
  const [syncResult, setSyncResult] = useState<FlushResult | null>(null);

  const [csvText, setCsvText] = useState('code,name,criticality,serial\nCSV-100,Press 100,A,SN-100');
  const [csvKind, setCsvKind] = useState<'assets' | 'parts'>('assets');
  const [importReport, setImportReport] = useState<CsvImportReport | null>(null);

  function handleQueueClose(e: React.FormEvent) {
    e.preventDefault();
    if (!woId.trim()) return;
    queue.enqueueWorkOrderClose(woId.trim(), downtime, note.trim() || 'Closed offline');
    setQueuedItems(queue.list());
    setWoId('');
    setNote('');
  }

  async function handleFlushQueue() {
    const result = await queue.flush();
    setSyncResult(result);
    setQueuedItems(queue.list());
    if (result.authRequired) {
      onError('Session or CSRF token expired. Sign in again and retry sync.');
    }
    if (result.synced > 0) {
      await onRefresh();
    }
  }

  async function handleCsvImport(e: React.FormEvent) {
    e.preventDefault();
    try {
      const report =
        csvKind === 'assets' ? await cmmsApi.importAssetsCsv(csvText) : await cmmsApi.importPartsCsv(csvText);
      setImportReport(report);
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : 'CSV import failed');
    }
  }

  return (
    <section className="split-2">
      <div className="card">
        <h2>Offline Technician Queue (PWA)</h2>
        <form onSubmit={handleQueueClose} className="row-form">
          <input placeholder="Work Order ID" value={woId} onChange={(e) => setWoId(e.target.value)} />
          <input
            type="number"
            min={0}
            aria-label="Downtime min"
            value={downtime}
            onChange={(e) => setDowntime(Number(e.target.value))}
          />
          <input placeholder="Closure note" value={note} onChange={(e) => setNote(e.target.value)} />
          <button type="submit">Queue Offline Close</button>
        </form>

        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 8 }}>
          <strong>Pending Items: {queuedItems.length}</strong>
          <button className="primary" onClick={() => void handleFlushQueue()}>
            Sync Now
          </button>
        </div>

        {syncResult && (
          <p data-testid="sync-summary">
            Synced: {syncResult.synced} · Conflicts: {syncResult.conflicts.length} · Remaining: {syncResult.remaining}
          </p>
        )}

        <ul>
          {queuedItems.map((item) => (
            <li key={item.idempotencyKey}>
              <code>{item.kind}</code> ({item.idempotencyKey})
            </li>
          ))}
        </ul>
      </div>

      <div className="card">
        <h2>Bulk CSV Onboarding</h2>
        <form onSubmit={handleCsvImport}>
          <div className="row-form">
            <select
              aria-label="CSV type"
              value={csvKind}
              onChange={(e) => setCsvKind(e.target.value as 'assets' | 'parts')}
            >
              <option value="assets">Assets CSV</option>
              <option value="parts">Spare Parts CSV</option>
            </select>
            <button type="submit" className="primary">
              Import CSV
            </button>
          </div>
          <textarea
            aria-label="CSV content"
            rows={5}
            style={{ width: '100%' }}
            value={csvText}
            onChange={(e) => setCsvText(e.target.value)}
          />
        </form>

        {importReport && (
          <div data-testid="csv-report" style={{ marginTop: 10 }}>
            <strong>
              Imported: {importReport.imported} · Failed: {importReport.failed}
            </strong>
            {importReport.rowErrors.length > 0 && (
              <ul>
                {importReport.rowErrors.map((err) => (
                  <li key={`${err.row}-${err.key}`}>
                    Row {err.row} ({err.key}): {err.error}
                  </li>
                ))}
              </ul>
            )}
          </div>
        )}
      </div>
    </section>
  );
}
