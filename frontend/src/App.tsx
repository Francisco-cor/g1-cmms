import { useEffect, useState } from 'react';
import { cmmsApi } from './api/client';
import type { AssetDto, Criticality, KpiReportDto, PartDto, PmPlanDto, WorkOrderDto, WorkOrderStatus } from './api/types';

type Tab = 'assets' | 'workorders' | 'inventory' | 'pm' | 'kpis';

const NEXT_TRANSITIONS: Record<WorkOrderStatus, WorkOrderStatus[]> = {
  REQUESTED: ['APPROVED', 'CANCELLED'],
  APPROVED: ['SCHEDULED', 'CANCELLED'],
  SCHEDULED: ['IN_PROGRESS', 'CANCELLED'],
  IN_PROGRESS: ['ON_HOLD', 'COMPLETED', 'CANCELLED'],
  ON_HOLD: ['IN_PROGRESS', 'CANCELLED'],
  COMPLETED: ['CLOSED'],
  CLOSED: [],
  CANCELLED: [],
};

export function App() {
  const [tab, setTab] = useState<Tab>('workorders');
  const [assets, setAssets] = useState<AssetDto[]>([]);
  const [workOrders, setWorkOrders] = useState<WorkOrderDto[]>([]);
  const [parts, setParts] = useState<PartDto[]>([]);
  const [pmPlans, setPmPlans] = useState<PmPlanDto[]>([]);
  const [kpis, setKpis] = useState<KpiReportDto | null>(null);
  const [error, setError] = useState<string | null>(null);

  const [assetCode, setAssetCode] = useState('');
  const [assetName, setAssetName] = useState('');
  const [criticality, setCriticality] = useState<Criticality>('B');
  const [woAssetId, setWoAssetId] = useState('');
  const [woTitle, setWoTitle] = useState('');
  const [partSku, setPartSku] = useState('');
  const [partName, setPartName] = useState('');

  async function refreshAll() {
    try {
      const [aPage, wos, ps, pms, kpi] = await Promise.all([
        cmmsApi.listAssets(),
        cmmsApi.listWorkOrders(),
        cmmsApi.listParts(),
        cmmsApi.listPmPlans(),
        cmmsApi.getKpis(),
      ]);
      setAssets(aPage.items);
      setWorkOrders(wos);
      setParts(ps);
      setPmPlans(pms);
      setKpis(kpi);
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load data');
    }
  }

  useEffect(() => {
    void refreshAll();
  }, []);

  async function handleCreateAsset(e: React.FormEvent) {
    e.preventDefault();
    if (!assetCode.trim() || !assetName.trim()) return;
    await cmmsApi.createAsset({ code: assetCode, name: assetName, criticality });
    setAssetCode('');
    setAssetName('');
    await refreshAll();
  }

  async function handleCreateWorkOrder(e: React.FormEvent) {
    e.preventDefault();
    if (!woAssetId || !woTitle.trim()) return;
    await cmmsApi.createWorkOrder({ assetId: woAssetId, type: 'CORRECTIVE', title: woTitle, priority: 'HIGH' });
    setWoTitle('');
    await refreshAll();
  }

  async function handleTransition(woId: string, to: WorkOrderStatus) {
    await cmmsApi.transitionWorkOrder(woId, {
      to,
      holdReason: to === 'ON_HOLD' ? 'PARTS' : undefined,
      downtimeMin: to === 'COMPLETED' ? 30 : undefined,
    });
    await refreshAll();
  }

  async function handleCreatePart(e: React.FormEvent) {
    e.preventDefault();
    if (!partSku.trim() || !partName.trim()) return;
    await cmmsApi.createPart({ sku: partSku, name: partName, unit: 'EA', reorderPoint: 5 });
    setPartSku('');
    setPartName('');
    await refreshAll();
  }

  return (
    <div style={{ fontFamily: 'Inter, system-ui, sans-serif', maxWidth: 1080, margin: '0 auto', padding: '1.5rem' }}>
      <header style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 20 }}>
        <div>
          <h1 style={{ margin: 0 }}>G1 CMMS</h1>
          <small style={{ color: '#555' }}>Multi-Tenant Maintenance Operations Platform</small>
        </div>
        <nav style={{ display: 'flex', gap: 8 }}>
          {(['workorders', 'assets', 'inventory', 'pm', 'kpis'] as Tab[]).map((t) => (
            <button
              key={t}
              onClick={() => setTab(t)}
              style={{
                padding: '6px 12px',
                fontWeight: tab === t ? 700 : 400,
                background: tab === t ? '#111827' : '#f3f4f6',
                color: tab === t ? '#fff' : '#111',
                border: '1px solid #d1d5db',
                borderRadius: 6,
                cursor: 'pointer',
              }}
            >
              {t.toUpperCase()}
            </button>
          ))}
        </nav>
      </header>

      {error && (
        <div role="alert" style={{ padding: 10, marginBottom: 12, background: '#fee2e2', color: '#991b1b', borderRadius: 6 }}>
          {error}
        </div>
      )}

      {tab === 'workorders' && (
        <section>
          <h2>Work Orders (State Machine)</h2>
          <form onSubmit={handleCreateWorkOrder} style={{ display: 'flex', gap: 8, marginBottom: 16 }}>
            <select value={woAssetId} onChange={(e) => setWoAssetId(e.target.value)} aria-label="Asset">
              <option value="">Select asset...</option>
              {assets.map((a) => (
                <option key={a.id} value={a.id}>
                  {a.code} — {a.name}
                </option>
              ))}
            </select>
            <input placeholder="Failure description" value={woTitle} onChange={(e) => setWoTitle(e.target.value)} />
            <button type="submit">Create Work Order</button>
          </form>
          <table style={{ width: '100%', borderCollapse: 'collapse' }} border={1} cellPadding={8}>
            <thead>
              <tr>
                <th>Folio</th>
                <th>Title</th>
                <th>Type</th>
                <th>Status</th>
                <th>Actions</th>
              </tr>
            </thead>
            <tbody>
              {workOrders.map((wo) => (
                <tr key={wo.id}>
                  <td>{wo.number}</td>
                  <td>{wo.title}</td>
                  <td>{wo.type}</td>
                  <td>
                    {wo.status}
                    {wo.holdReason ? ` (${wo.holdReason})` : ''}
                  </td>
                  <td style={{ display: 'flex', gap: 4, flexWrap: 'wrap' }}>
                    {NEXT_TRANSITIONS[wo.status].map((next) => (
                      <button key={next} onClick={() => void handleTransition(wo.id, next)}>
                        → {next}
                      </button>
                    ))}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}

      {tab === 'assets' && (
        <section>
          <h2>Assets Hierarchy</h2>
          <form onSubmit={handleCreateAsset} style={{ display: 'flex', gap: 8, marginBottom: 16 }}>
            <input placeholder="Code" value={assetCode} onChange={(e) => setAssetCode(e.target.value)} />
            <input placeholder="Asset name" value={assetName} onChange={(e) => setAssetName(e.target.value)} />
            <select value={criticality} onChange={(e) => setCriticality(e.target.value as Criticality)}>
              <option value="A">Criticality A</option>
              <option value="B">Criticality B</option>
              <option value="C">Criticality C</option>
            </select>
            <button type="submit">Create Asset</button>
          </form>
          <table style={{ width: '100%', borderCollapse: 'collapse' }} border={1} cellPadding={8}>
            <thead>
              <tr>
                <th>Code</th>
                <th>Name</th>
                <th>Criticality</th>
                <th>Status</th>
                <th>Version</th>
              </tr>
            </thead>
            <tbody>
              {assets.map((a) => (
                <tr key={a.id}>
                  <td>{a.code}</td>
                  <td>{a.name}</td>
                  <td>{a.criticality}</td>
                  <td>{a.status}</td>
                  <td>v{a.version}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}

      {tab === 'inventory' && (
        <section>
          <h2>Spare Parts Catalog</h2>
          <form onSubmit={handleCreatePart} style={{ display: 'flex', gap: 8, marginBottom: 16 }}>
            <input placeholder="SKU" value={partSku} onChange={(e) => setPartSku(e.target.value)} />
            <input placeholder="Part name" value={partName} onChange={(e) => setPartName(e.target.value)} />
            <button type="submit">Add Part</button>
          </form>
          <ul>
            {parts.map((p) => (
              <li key={p.id}>
                <strong>{p.sku}</strong> — {p.name} ({p.unit}, reorder ≤ {p.reorderPoint})
              </li>
            ))}
          </ul>
        </section>
      )}

      {tab === 'pm' && (
        <section>
          <h2>Preventive Maintenance Plans</h2>
          <ul>
            {pmPlans.map((p) => (
              <li key={p.id}>
                <strong>{p.name}</strong> [{p.triggerType}] {p.rrule ?? ''} (lead {p.leadDays}d)
              </li>
            ))}
          </ul>
        </section>
      )}

      {tab === 'kpis' && kpis && (
        <section>
          <h2>Reliability KPIs</h2>
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(4, 1fr)', gap: 12 }}>
            <div style={{ padding: 12, border: '1px solid #ddd', borderRadius: 8 }}>
              <div>MTTR</div>
              <strong>{kpis.mttrMinutes} min</strong>
            </div>
            <div style={{ padding: 12, border: '1px solid #ddd', borderRadius: 8 }}>
              <div>MTBF</div>
              <strong>{kpis.mtbfHours} h</strong>
            </div>
            <div style={{ padding: 12, border: '1px solid #ddd', borderRadius: 8 }}>
              <div>PM Compliance</div>
              <strong>{kpis.pmCompliancePercent}%</strong>
            </div>
            <div style={{ padding: 12, border: '1px solid #ddd', borderRadius: 8 }}>
              <div>Open Backlog</div>
              <strong>{kpis.openBacklogCount}</strong>
            </div>
          </div>
        </section>
      )}
    </div>
  );
}
