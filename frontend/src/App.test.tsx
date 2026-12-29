import { render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { App } from './App';

describe('F0 App', () => {
  it('renders baseline heading and forms', () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true, json: async () => [] }));
    render(<App />);
    expect(screen.getByText('G1 CMMS — Baseline (F0)')).toBeTruthy();
    expect(screen.getByText('Add Asset')).toBeTruthy();
    expect(screen.getByText('Add Work Order')).toBeTruthy();
  });
});
