import { useState } from 'react';
import { cmmsApi } from '../api/client';
import type { AssetDto, AssetModelDto, Criticality, SiteDto } from '../api/types';

interface Props {
  sites: SiteDto[];
  models: AssetModelDto[];
  assets: AssetDto[];
  onRefresh: () => Promise<void>;
  onError: (msg: string) => void;
}

export function AssetsTreeView({ sites, models, assets, onRefresh, onError }: Props) {
  const [siteName, setSiteName] = useState('');
  const [mfr, setMfr] = useState('');
  const [modelName, setModelName] = useState('');
  const [assetCode, setAssetCode] = useState('');
  const [assetName, setAssetName] = useState('');
  const [criticality, setCriticality] = useState<Criticality>('B');
  const [qrSvg, setQrSvg] = useState<string | null>(null);
  const [qrCodeLabel, setQrCodeLabel] = useState<string>('');

  async function handleCreateSite(e: React.FormEvent) {
    e.preventDefault();
    if (!siteName.trim()) return;
    try {
      await cmmsApi.createSite(siteName.trim());
      setSiteName('');
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to create site');
    }
  }

  async function handleCreateModel(e: React.FormEvent) {
    e.preventDefault();
    if (!mfr.trim() || !modelName.trim()) return;
    try {
      await cmmsApi.createAssetModel(mfr.trim(), modelName.trim());
      setMfr('');
      setModelName('');
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to create asset model');
    }
  }

  async function handleCreateAsset(e: React.FormEvent) {
    e.preventDefault();
    if (!assetCode.trim() || !assetName.trim()) return;
    try {
      await cmmsApi.createAsset({ code: assetCode.trim(), name: assetName.trim(), criticality });
      setAssetCode('');
      setAssetName('');
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to create asset');
    }
  }

  async function handleShowQr(asset: AssetDto) {
    try {
      const svg = await cmmsApi.getAssetQrSvg(asset.id);
      setQrCodeLabel(asset.code);
      setQrSvg(svg);
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to fetch QR label');
    }
  }

  return (
    <section>
      <div className="split-2">
        <div className="card">
          <h3>Sites ({sites.length})</h3>
          <form onSubmit={handleCreateSite} className="row-form">
            <input placeholder="Plant site name" value={siteName} onChange={(e) => setSiteName(e.target.value)} />
            <button type="submit">Add Site</button>
          </form>
          <ul>
            {sites.map((s) => (
              <li key={s.id}>{s.name}</li>
            ))}
          </ul>
        </div>

        <div className="card">
          <h3>Asset Models ({models.length})</h3>
          <form onSubmit={handleCreateModel} className="row-form">
            <input placeholder="Manufacturer" value={mfr} onChange={(e) => setMfr(e.target.value)} />
            <input placeholder="Model" value={modelName} onChange={(e) => setModelName(e.target.value)} />
            <button type="submit">Add Model</button>
          </form>
          <ul>
            {models.map((m) => (
              <li key={m.id}>
                {m.manufacturer} — <strong>{m.model}</strong>
              </li>
            ))}
          </ul>
        </div>
      </div>

      <div className="card">
        <h2>Assets Hierarchy &amp; QR Labels</h2>
        <form onSubmit={handleCreateAsset} className="row-form">
          <input placeholder="Code" value={assetCode} onChange={(e) => setAssetCode(e.target.value)} />
          <input placeholder="Asset name" value={assetName} onChange={(e) => setAssetName(e.target.value)} />
          <select value={criticality} onChange={(e) => setCriticality(e.target.value as Criticality)}>
            <option value="A">Criticality A</option>
            <option value="B">Criticality B</option>
            <option value="C">Criticality C</option>
          </select>
          <button type="submit" className="primary">
            Create Asset
          </button>
        </form>

        <table>
          <thead>
            <tr>
              <th>Code</th>
              <th>Name</th>
              <th>Criticality</th>
              <th>Status</th>
              <th>Version</th>
              <th>QR Label</th>
            </tr>
          </thead>
          <tbody>
            {assets.map((a) => (
              <tr key={a.id}>
                <td>{a.code}</td>
                <td>{a.name}</td>
                <td>
                  <span className={`badge crit-${a.criticality}`}>{a.criticality}</span>
                </td>
                <td>{a.status}</td>
                <td>v{a.version}</td>
                <td>
                  <button onClick={() => void handleShowQr(a)}>QR SVG</button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>

        {qrSvg && (
          <div className="drawer" data-testid="qr-preview">
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
              <h4>Printable QR Label — {qrCodeLabel}</h4>
              <button onClick={() => setQrSvg(null)}>Close</button>
            </div>
            <div dangerouslySetInnerHTML={{ __html: qrSvg }} />
          </div>
        )}
      </div>
    </section>
  );
}
