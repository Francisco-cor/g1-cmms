import { useEffect, useState } from 'react';
import { cmmsApi } from './api/client';
import type {
  AssetDto,
  AssetModelDto,
  AuditLogEntryDto,
  KpiReportDto,
  PartDto,
  PmPlanDto,
  SiteDto,
  TenantUsageSummary,
  WorkOrderDto,
} from './api/types';
import { AssetsTreeView } from './components/AssetsTreeView';
import { FieldOpsView } from './components/FieldOpsView';
import { InventoryView } from './components/InventoryView';
import { PlatformAdminView } from './components/PlatformAdminView';
import { PreventiveView } from './components/PreventiveView';
import { WorkOrdersView } from './components/WorkOrdersView';

type Tab = 'workorders' | 'assets' | 'inventory' | 'pm' | 'field' | 'kpis';

export function App() {
  const [tab, setTab] = useState<Tab>('workorders');
  const [sites, setSites] = useState<SiteDto[]>([]);
  const [models, setModels] = useState<AssetModelDto[]>([]);
  const [assets, setAssets] = useState<AssetDto[]>([]);
  const [workOrders, setWorkOrders] = useState<WorkOrderDto[]>([]);
  const [parts, setParts] = useState<PartDto[]>([]);
  const [pmPlans, setPmPlans] = useState<PmPlanDto[]>([]);
  const [kpis, setKpis] = useState<KpiReportDto | null>(null);
  const [usage, setUsage] = useState<TenantUsageSummary | null>(null);
  const [auditLog, setAuditLog] = useState<AuditLogEntryDto[]>([]);
  const [error, setError] = useState<string | null>(null);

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

      const [siteList, modelList, usageData, auditEntries] = await Promise.all([
        cmmsApi.listSites().catch(() => []),
        cmmsApi.listAssetModels().catch(() => []),
        cmmsApi.getMeteringUsage().catch(() => null),
        cmmsApi.listAuditLog().catch(() => []),
      ]);
      setSites(siteList);
      setModels(modelList);
      setUsage(usageData);
      setAuditLog(auditEntries);
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load data');
    }
  }

  useEffect(() => {
    void refreshAll();
  }, []);

  return (
    <div className="app-shell">
      <header className="topbar">
        <div>
          <h1>G1 CMMS</h1>
          <small>Multi-Tenant Industrial Maintenance Platform (F0–F6 + E1–E5)</small>
        </div>
        <nav className="nav-tabs" aria-label="Primary navigation">
          {(
            [
              ['workorders', 'WORKORDERS'],
              ['assets', 'ASSETS'],
              ['inventory', 'INVENTORY'],
              ['pm', 'PM'],
              ['field', 'FIELD / PWA'],
              ['kpis', 'KPIS & ADMIN'],
            ] as Array<[Tab, string]>
          ).map(([key, label]) => (
            <button
              key={key}
              onClick={() => setTab(key)}
              className={`nav-btn ${tab === key ? 'active' : ''}`}
            >
              {label}
            </button>
          ))}
        </nav>
      </header>

      {error && (
        <div role="alert" className="alert-error">
          {error}
        </div>
      )}

      {tab === 'workorders' && (
        <WorkOrdersView assets={assets} workOrders={workOrders} onRefresh={refreshAll} onError={setError} />
      )}
      {tab === 'assets' && (
        <AssetsTreeView sites={sites} models={models} assets={assets} onRefresh={refreshAll} onError={setError} />
      )}
      {tab === 'inventory' && <InventoryView parts={parts} onRefresh={refreshAll} onError={setError} />}
      {tab === 'pm' && <PreventiveView pmPlans={pmPlans} onRefresh={refreshAll} onError={setError} />}
      {tab === 'field' && <FieldOpsView onRefresh={refreshAll} onError={setError} />}
      {tab === 'kpis' && <PlatformAdminView kpis={kpis} usage={usage} auditLog={auditLog} onError={setError} />}
    </div>
  );
}
