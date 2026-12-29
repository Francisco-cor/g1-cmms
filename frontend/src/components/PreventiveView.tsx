import { useState } from 'react';
import { cmmsApi } from '../api/client';
import type { PmPlanDto } from '../api/types';

interface Props {
  pmPlans: PmPlanDto[];
  onRefresh: () => Promise<void>;
  onError: (msg: string) => void;
}

export function PreventiveView({ pmPlans, onRefresh, onError }: Props) {
  const [generatedCount, setGeneratedCount] = useState<number | null>(null);

  async function handleToggleActive(plan: PmPlanDto) {
    try {
      await cmmsApi.patchPmPlan(plan.id, { active: !plan.active });
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to toggle PM plan');
    }
  }

  async function handleGenerateDue() {
    try {
      const created = await cmmsApi.generateDuePm();
      setGeneratedCount(created.length);
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to generate preventive WOs');
    }
  }

  return (
    <section className="card">
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 12 }}>
        <h2 style={{ margin: 0 }}>Preventive Maintenance Plans</h2>
        <button className="primary" onClick={() => void handleGenerateDue()}>
          Generate Due WOs
        </button>
      </div>
      {generatedCount !== null && <p>Generated {generatedCount} preventive work order(s).</p>}

      <table>
        <thead>
          <tr>
            <th>Plan</th>
            <th>Trigger</th>
            <th>Schedule</th>
            <th>Lead Days</th>
            <th>Status</th>
            <th>Action</th>
          </tr>
        </thead>
        <tbody>
          {pmPlans.map((p) => (
            <tr key={p.id}>
              <td>
                <strong>{p.name}</strong>
              </td>
              <td>{p.triggerType}</td>
              <td>{p.rrule ?? 'Meter threshold'}</td>
              <td>{p.leadDays}d</td>
              <td>
                <span className="badge">{p.active ? 'ACTIVE' : 'PAUSED'}</span>
              </td>
              <td>
                <button onClick={() => void handleToggleActive(p)}>{p.active ? 'Pause' : 'Resume'}</button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
