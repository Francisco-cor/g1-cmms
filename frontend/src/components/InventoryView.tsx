import { useState } from 'react';
import { cmmsApi } from '../api/client';
import type { PartDto, StockMovementDto } from '../api/types';

interface Props {
  parts: PartDto[];
  onRefresh: () => Promise<void>;
  onError: (msg: string) => void;
}

export function InventoryView({ parts, onRefresh, onError }: Props) {
  const [sku, setSku] = useState('');
  const [name, setName] = useState('');
  const [reorderPoint, setReorderPoint] = useState(5);
  const [selectedPart, setSelectedPart] = useState<PartDto | null>(null);
  const [movements, setMovements] = useState<StockMovementDto[]>([]);

  async function handleCreatePart(e: React.FormEvent) {
    e.preventDefault();
    if (!sku.trim() || !name.trim()) return;
    try {
      await cmmsApi.createPart({ sku: sku.trim(), name: name.trim(), unit: 'EA', reorderPoint });
      setSku('');
      setName('');
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to create part');
    }
  }

  async function handleShowLedger(part: PartDto) {
    setSelectedPart(part);
    try {
      setMovements(await cmmsApi.listPartMovements(part.id));
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to load stock movements');
    }
  }

  return (
    <section className="card">
      <h2>Spare Parts Catalog &amp; Movement Ledger</h2>
      <form onSubmit={handleCreatePart} className="row-form">
        <input placeholder="SKU" value={sku} onChange={(e) => setSku(e.target.value)} />
        <input placeholder="Part name" value={name} onChange={(e) => setName(e.target.value)} />
        <input
          type="number"
          min={0}
          aria-label="Reorder point"
          value={reorderPoint}
          onChange={(e) => setReorderPoint(Number(e.target.value))}
        />
        <button type="submit" className="primary">
          Add Part
        </button>
      </form>

      <table>
        <thead>
          <tr>
            <th>SKU</th>
            <th>Name</th>
            <th>Unit</th>
            <th>Reorder Point</th>
            <th>Ledger</th>
          </tr>
        </thead>
        <tbody>
          {parts.map((p) => (
            <tr key={p.id}>
              <td>
                <strong>{p.sku}</strong>
              </td>
              <td>{p.name}</td>
              <td>{p.unit}</td>
              <td>{p.reorderPoint}</td>
              <td>
                <button onClick={() => void handleShowLedger(p)}>View Ledger</button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>

      {selectedPart && (
        <div className="drawer">
          <h4>Immutable Stock Movements — {selectedPart.sku}</h4>
          {movements.length === 0 ? (
            <p>No movements recorded yet.</p>
          ) : (
            <ul>
              {movements.map((m) => (
                <li key={m.id}>
                  <strong>{m.reason}</strong> qty={m.qty} by {m.actor}
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
    </section>
  );
}
