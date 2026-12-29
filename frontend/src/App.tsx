import { useEffect, useState } from 'react';

interface Asset {
  id: string;
  code: string;
  name: string;
  status: string;
}

interface WorkOrder {
  id: string;
  assetId: string;
  title: string;
  status: string;
  priority: string;
}

export function App() {
  const [assets, setAssets] = useState<Asset[]>([]);
  const [workOrders, setWorkOrders] = useState<WorkOrder[]>([]);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [woTitle, setWoTitle] = useState('');
  const [woAssetId, setWoAssetId] = useState('');

  async function refresh() {
    const [aRes, wRes] = await Promise.all([fetch('/api/assets'), fetch('/api/work-orders')]);
    if (aRes.ok) setAssets(await aRes.json());
    if (wRes.ok) setWorkOrders(await wRes.json());
  }

  useEffect(() => {
    refresh().catch(() => {});
  }, []);

  async function createAsset(e: React.FormEvent) {
    e.preventDefault();
    if (!code || !name) return;
    await fetch('/api/assets', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ code, name, status: 'OPERATIONAL' }),
    });
    setCode('');
    setName('');
    await refresh();
  }

  async function createWorkOrder(e: React.FormEvent) {
    e.preventDefault();
    if (!woAssetId || !woTitle) return;
    await fetch('/api/work-orders', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ assetId: woAssetId, title: woTitle, status: 'OPEN', priority: 'MEDIUM' }),
    });
    setWoTitle('');
    await refresh();
  }

  return (
    <main style={{ fontFamily: 'system-ui, sans-serif', maxWidth: 960, margin: '2rem auto', padding: '0 1rem' }}>
      <h1>G1 CMMS — Baseline (F0)</h1>

      <section>
        <h2>Assets</h2>
        <form onSubmit={createAsset} style={{ display: 'flex', gap: 8, marginBottom: 12 }}>
          <input placeholder="Code (e.g. INJ-001)" value={code} onChange={(e) => setCode(e.target.value)} />
          <input placeholder="Asset name" value={name} onChange={(e) => setName(e.target.value)} />
          <button type="submit">Add Asset</button>
        </form>
        <table border={1} cellPadding={6} style={{ width: '100%', borderCollapse: 'collapse' }}>
          <thead>
            <tr>
              <th>Code</th>
              <th>Name</th>
              <th>Status</th>
            </tr>
          </thead>
          <tbody>
            {assets.map((a) => (
              <tr key={a.id}>
                <td>{a.code}</td>
                <td>{a.name}</td>
                <td>{a.status}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>

      <section style={{ marginTop: 24 }}>
        <h2>Work Orders</h2>
        <form onSubmit={createWorkOrder} style={{ display: 'flex', gap: 8, marginBottom: 12 }}>
          <select value={woAssetId} onChange={(e) => setWoAssetId(e.target.value)}>
            <option value="">Select asset...</option>
            {assets.map((a) => (
              <option key={a.id} value={a.id}>
                {a.code} — {a.name}
              </option>
            ))}
          </select>
          <input placeholder="Work order title" value={woTitle} onChange={(e) => setWoTitle(e.target.value)} />
          <button type="submit">Add Work Order</button>
        </form>
        <table border={1} cellPadding={6} style={{ width: '100%', borderCollapse: 'collapse' }}>
          <thead>
            <tr>
              <th>Title</th>
              <th>Priority</th>
              <th>Status</th>
            </tr>
          </thead>
          <tbody>
            {workOrders.map((w) => (
              <tr key={w.id}>
                <td>{w.title}</td>
                <td>{w.priority}</td>
                <td>{w.status}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>
    </main>
  );
}
