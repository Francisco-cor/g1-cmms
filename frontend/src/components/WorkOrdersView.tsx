import { useState } from 'react';
import { cmmsApi } from '../api/client';
import type {
  AssetDto,
  SuggestionDto,
  WorkOrderAttachmentDto,
  WorkOrderDto,
  WorkOrderEventDto,
  WorkOrderStatus,
  WorkOrderTaskDto,
} from '../api/types';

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

interface Props {
  assets: AssetDto[];
  workOrders: WorkOrderDto[];
  onRefresh: () => Promise<void>;
  onError: (msg: string) => void;
}

export function WorkOrdersView({ assets, workOrders, onRefresh, onError }: Props) {
  const [statusFilter, setStatusFilter] = useState<string>('ALL');
  const [woAssetId, setWoAssetId] = useState('');
  const [woTitle, setWoTitle] = useState('');
  const [woPriority, setWoPriority] = useState('HIGH');

  const [selected, setSelected] = useState<WorkOrderDto | null>(null);
  const [events, setEvents] = useState<WorkOrderEventDto[]>([]);
  const [tasks, setTasks] = useState<WorkOrderTaskDto[]>([]);
  const [suggestions, setSuggestions] = useState<SuggestionDto[]>([]);
  const [attachments, setAttachments] = useState<WorkOrderAttachmentDto[]>([]);
  const [newTaskDesc, setNewTaskDesc] = useState('');

  const filtered = statusFilter === 'ALL' ? workOrders : workOrders.filter((w) => w.status === statusFilter);

  async function openDetail(wo: WorkOrderDto) {
    setSelected(wo);
    try {
      const [ev, tk, sug, att] = await Promise.all([
        cmmsApi.listWorkOrderEvents(wo.id),
        cmmsApi.listWorkOrderTasks(wo.id),
        cmmsApi.listSuggestions(wo.id),
        cmmsApi.listWorkOrderAttachments(wo.id),
      ]);
      setEvents(ev);
      setTasks(tk);
      setSuggestions(sug);
      setAttachments(att);
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to load work order detail');
    }
  }

  async function handleCreate(e: React.FormEvent) {
    e.preventDefault();
    if (!woAssetId || !woTitle.trim()) return;
    try {
      await cmmsApi.createWorkOrder({
        assetId: woAssetId,
        type: 'CORRECTIVE',
        title: woTitle.trim(),
        priority: woPriority,
      });
      setWoTitle('');
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Create failed');
    }
  }

  async function handleTransition(woId: string, to: WorkOrderStatus) {
    try {
      const updated = await cmmsApi.transitionWorkOrder(woId, {
        to,
        holdReason: to === 'ON_HOLD' ? 'PARTS' : undefined,
        downtimeMin: to === 'COMPLETED' ? 30 : undefined,
      });
      await onRefresh();
      if (selected?.id === woId) {
        await openDetail(updated);
      }
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Transition failed');
    }
  }

  async function handleAddTask(e: React.FormEvent) {
    e.preventDefault();
    if (!selected || !newTaskDesc.trim()) return;
    try {
      await cmmsApi.addWorkOrderTask(selected.id, newTaskDesc.trim());
      setNewTaskDesc('');
      await openDetail(selected);
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Add task failed');
    }
  }

  async function handleToggleTask(task: WorkOrderTaskDto) {
    if (!selected) return;
    try {
      await cmmsApi.toggleWorkOrderTask(selected.id, task.id, !task.done);
      await openDetail(selected);
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Toggle task failed');
    }
  }

  async function handleSuggestionDecision(sugId: string, decision: 'ACCEPTED' | 'REJECTED') {
    if (!selected) return;
    try {
      await cmmsApi.decideSuggestion(sugId, decision);
      await openDetail(selected);
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Decision failed');
    }
  }

  async function handlePresignSamplePhoto() {
    if (!selected) return;
    try {
      await cmmsApi.presignAttachment(selected.id, {
        fileName: `inspection-${selected.number}.jpg`,
        contentType: 'image/jpeg',
        sizeBytes: 245760,
      });
      await openDetail(selected);
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Attachment presign failed');
    }
  }

  return (
    <section className="card">
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 12 }}>
        <h2 style={{ margin: 0 }}>Work Orders (State Machine)</h2>
        <select aria-label="Status filter" value={statusFilter} onChange={(e) => setStatusFilter(e.target.value)}>
          <option value="ALL">All Statuses</option>
          {Object.keys(NEXT_TRANSITIONS).map((s) => (
            <option key={s} value={s}>
              {s}
            </option>
          ))}
        </select>
      </div>

      <form onSubmit={handleCreate} className="row-form">
        <select value={woAssetId} onChange={(e) => setWoAssetId(e.target.value)} aria-label="Asset">
          <option value="">Select asset...</option>
          {assets.map((a) => (
            <option key={a.id} value={a.id}>
              {a.code} — {a.name}
            </option>
          ))}
        </select>
        <input placeholder="Failure description" value={woTitle} onChange={(e) => setWoTitle(e.target.value)} />
        <select aria-label="Priority" value={woPriority} onChange={(e) => setWoPriority(e.target.value)}>
          <option value="LOW">LOW</option>
          <option value="MEDIUM">MEDIUM</option>
          <option value="HIGH">HIGH</option>
          <option value="CRITICAL">CRITICAL</option>
        </select>
        <button type="submit" className="primary">
          Create Work Order
        </button>
      </form>

      <table>
        <thead>
          <tr>
            <th>Folio</th>
            <th>Title</th>
            <th>Priority</th>
            <th>Status</th>
            <th>Transitions</th>
            <th>Detail</th>
          </tr>
        </thead>
        <tbody>
          {filtered.map((wo) => (
            <tr key={wo.id}>
              <td>{wo.number}</td>
              <td>{wo.title}</td>
              <td>
                <span className="badge">{wo.priority}</span>
              </td>
              <td>
                <span className="badge">
                  {wo.status}
                  {wo.holdReason ? ` (${wo.holdReason})` : ''}
                </span>
              </td>
              <td style={{ display: 'flex', gap: 4, flexWrap: 'wrap' }}>
                {NEXT_TRANSITIONS[wo.status].map((next) => (
                  <button key={next} onClick={() => void handleTransition(wo.id, next)}>
                    → {next}
                  </button>
                ))}
              </td>
              <td>
                <button onClick={() => void openDetail(wo)}>Inspect</button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>

      {selected && (
        <div className="drawer" data-testid="wo-detail-drawer">
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
            <h3 style={{ margin: 0 }}>
              {selected.number} — {selected.title}
            </h3>
            <button onClick={() => setSelected(null)}>Close</button>
          </div>

          <div className="split-2" style={{ marginTop: 12 }}>
            <div>
              <h4>Checklist Tasks ({tasks.filter((t) => t.done).length}/{tasks.length})</h4>
              <form onSubmit={handleAddTask} className="row-form">
                <input
                  placeholder="Add checklist step"
                  value={newTaskDesc}
                  onChange={(e) => setNewTaskDesc(e.target.value)}
                />
                <button type="submit">Add Step</button>
              </form>
              <ul>
                {tasks.map((t) => (
                  <li key={t.id}>
                    <label>
                      <input type="checkbox" checked={t.done} onChange={() => void handleToggleTask(t)} /> #{t.seq}{' '}
                      {t.description} {t.doneBy ? `(by ${t.doneBy})` : ''}
                    </label>
                  </li>
                ))}
              </ul>

              <h4>Attachments (Tenant-Prefixed S3)</h4>
              <button onClick={() => void handlePresignSamplePhoto()}>Request Presigned Photo Upload</button>
              <ul>
                {attachments.map((att) => (
                  <li key={att.id}>
                    {att.fileName} ({att.contentType}) — <code>{att.s3Key}</code>
                  </li>
                ))}
              </ul>
            </div>

            <div>
              <h4>G2 AI Suggestions</h4>
              {suggestions.length === 0 ? (
                <p style={{ color: '#64748b' }}>No AI suggestions for this work order.</p>
              ) : (
                <ul>
                  {suggestions.map((s) => (
                    <li key={s.id} style={{ marginBottom: 8 }}>
                      <strong>{s.source}</strong> ({s.modelVersion}) — <span className="badge">{s.status}</span>
                      <div>
                        <code>{JSON.stringify(s.payload)}</code>
                      </div>
                      {s.status === 'PENDING' && (
                        <div style={{ display: 'flex', gap: 6, marginTop: 4 }}>
                          <button className="ok" onClick={() => void handleSuggestionDecision(s.id, 'ACCEPTED')}>
                            Accept
                          </button>
                          <button className="danger" onClick={() => void handleSuggestionDecision(s.id, 'REJECTED')}>
                            Reject
                          </button>
                        </div>
                      )}
                    </li>
                  ))}
                </ul>
              )}

              <h4>Audit Timeline ({events.length})</h4>
              <ul>
                {events.map((ev) => (
                  <li key={ev.id}>
                    {ev.fromStatus ?? 'INIT'} → <strong>{ev.toStatus}</strong> ({ev.actor})
                    {ev.note ? `: ${ev.note}` : ''}
                  </li>
                ))}
              </ul>
            </div>
          </div>
        </div>
      )}
    </section>
  );
}
