import { useState } from 'react';
import { cmmsApi } from '../api/client';
import type { AuditLogEntryDto, KpiReportDto, TenantUsageSummary } from '../api/types';

interface Props {
  kpis: KpiReportDto | null;
  usage: TenantUsageSummary | null;
  auditLog: AuditLogEntryDto[];
  onError: (msg: string) => void;
}

export function PlatformAdminView({ kpis, usage, auditLog, onError }: Props) {
  const [exportStatus, setExportStatus] = useState<string | null>(null);

  async function handleExportTenant() {
    try {
      const bundle = await cmmsApi.exportTenantData();
      setExportStatus(`Exported tenant bundle (${Object.keys(bundle).length} sections)`);
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Export failed');
    }
  }

  return (
    <section>
      {kpis && (
        <div className="card">
          <h2>Reliability KPIs</h2>
          <div className="grid-4">
            <div className="kpi-tile">
              <div className="label">MTTR</div>
              <div className="value">{kpis.mttrMinutes} min</div>
            </div>
            <div className="kpi-tile">
              <div className="label">MTBF</div>
              <div className="value">{kpis.mtbfHours} h</div>
            </div>
            <div className="kpi-tile">
              <div className="label">PM Compliance</div>
              <div className="value">{kpis.pmCompliancePercent}%</div>
            </div>
            <div className="kpi-tile">
              <div className="label">Open Backlog</div>
              <div className="value">{kpis.openBacklogCount}</div>
            </div>
          </div>

          {kpis.failuresByMode.length > 0 && (
            <table>
              <thead>
                <tr>
                  <th>ISO 14224 Code</th>
                  <th>Failure Mode</th>
                  <th>Count</th>
                  <th>Avg Downtime</th>
                </tr>
              </thead>
              <tbody>
                {kpis.failuresByMode.map((f) => (
                  <tr key={f.code}>
                    <td>{f.code}</td>
                    <td>{f.name}</td>
                    <td>{f.count}</td>
                    <td>{f.avgDowntimeMin} min</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}

      <div className="split-2">
        <div className="card">
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
            <h3>Metering, Quotas &amp; Feature Flags</h3>
            <button onClick={() => void handleExportTenant()}>Export Tenant JSON</button>
          </div>
          {exportStatus && <p data-testid="export-status">{exportStatus}</p>}
          {usage ? (
            <div>
              <p>
                Work Orders: <strong>{usage.workOrdersThisMonth}</strong> / {usage.maxWorkOrdersMonth}
              </p>
              <p>
                AI Suggestions (G2): <strong>{usage.aiSuggestionsThisMonth}</strong> / {usage.maxAiCallsMonth}
              </p>
              <p>
                Estimated Monthly Unit Cost: <strong>${usage.estimatedMonthlyUnitCostUsd.toFixed(2)} USD</strong>
              </p>
              <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
                {Object.entries(usage.featureFlags).map(([k, v]) => (
                  <span key={k} className="badge">
                    {k}: {v ? 'ON' : 'OFF'}
                  </span>
                ))}
              </div>
            </div>
          ) : (
            <p>Metering summary unavailable.</p>
          )}
        </div>

        <div className="card">
          <h3>Recent Audit Log ({auditLog.length})</h3>
          {auditLog.length === 0 ? (
            <p>No audit entries yet.</p>
          ) : (
            <ul>
              {auditLog.map((e) => (
                <li key={e.id}>
                  <strong>{e.action}</strong> {e.entity} ({e.actor})
                </li>
              ))}
            </ul>
          )}
        </div>
      </div>
    </section>
  );
}
