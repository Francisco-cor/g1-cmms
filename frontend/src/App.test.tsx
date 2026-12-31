import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { App } from './App';

function stubDashboardFetch() {
  vi.stubGlobal(
    'fetch',
    vi.fn().mockImplementation((url: string) => {
      if (url.includes('/assets')) {
        return Promise.resolve({
          ok: true,
          status: 200,
          headers: { get: () => 'application/json' },
          json: async () => ({ items: [], limit: 50 }),
        });
      }
      if (url.includes('/reports/kpis')) {
        return Promise.resolve({
          ok: true,
          status: 200,
          headers: { get: () => 'application/json' },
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
      if (url.includes('/metering/usage')) {
        return Promise.resolve({
          ok: true,
          status: 200,
          headers: { get: () => 'application/json' },
          json: async () => ({
            tenantId: 't-1',
            workOrdersThisMonth: 5,
            aiSuggestionsThisMonth: 2,
            storageMbUsed: 4,
            maxWorkOrdersMonth: 1000,
            maxAiCallsMonth: 500,
            estimatedMonthlyUnitCostUsd: 2.52,
            featureFlags: { offline_pwa_v2: true },
          }),
        });
      }
      return Promise.resolve({
        ok: true,
        status: 200,
        headers: { get: () => 'application/json' },
        json: async () => [],
      });
    }),
  );
}

describe('G1 CMMS Full App Navigation (E4)', () => {
  it('switches across all 6 industrial CMMS workspaces', async () => {
    stubDashboardFetch();
    render(<App />);
    expect(screen.getByText('G1 CMMS')).toBeTruthy();
    await waitFor(() => expect(screen.getByText('Work Orders (State Machine)')).toBeTruthy());

    fireEvent.click(screen.getByText('ASSETS'));
    expect(screen.getByText('Assets Hierarchy & QR Labels')).toBeTruthy();

    fireEvent.click(screen.getByText('INVENTORY'));
    expect(screen.getByText('Spare Parts Catalog & Movement Ledger')).toBeTruthy();

    fireEvent.click(screen.getByText('PM'));
    expect(screen.getByText('Preventive Maintenance Plans')).toBeTruthy();

    fireEvent.click(screen.getByText('FIELD / PWA'));
    expect(screen.getByText('Offline Technician Queue (PWA)')).toBeTruthy();

    fireEvent.click(screen.getByText('KPIS & ADMIN'));
    expect(screen.getByText('Reliability KPIs')).toBeTruthy();
  });

  it('shows SSO sign-in prompt when backend returns 401 Unauthorized', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
        status: 401,
        headers: { get: () => 'application/problem+json' },
        json: async () => ({ title: 'Unauthorized', status: 401, detail: 'Authentication required' }),
      }),
    );
    render(<App />);
    await waitFor(() => expect(screen.getByText('Sign in with SSO (Keycloak)')).toBeTruthy());
  });
});
