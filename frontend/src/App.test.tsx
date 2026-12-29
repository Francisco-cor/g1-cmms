import { render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { App } from './App';

describe('G1 CMMS App (F1)', () => {
  it('renders navigation tabs and work order workspace', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string) => {
        if (url.includes('/assets')) {
          return Promise.resolve({ ok: true, status: 200, json: async () => ({ items: [], limit: 50 }) });
        }
        if (url.includes('/reports/kpis')) {
          return Promise.resolve({
            ok: true,
            status: 200,
            json: async () => ({
              from: '2026-01-01T00:00:00Z',
              to: '2026-01-31T00:00:00Z',
              mttrMinutes: 35,
              mtbfHours: 120,
              pmCompliancePercent: 95,
              openBacklogCount: 2,
              backlogByStatus: {},
              failuresByMode: [],
            }),
          });
        }
        return Promise.resolve({ ok: true, status: 200, json: async () => [] });
      }),
    );

    render(<App />);
    expect(screen.getByText('G1 CMMS')).toBeTruthy();
    await waitFor(() => {
      expect(screen.getByText('Work Orders (State Machine)')).toBeTruthy();
    });
  });
});
