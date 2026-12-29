import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { cmmsApi } from '../api/client';
import type { AssetDto } from '../api/types';
import { AssetsTreeView } from './AssetsTreeView';

const ASSET: AssetDto = {
  id: 'a-1',
  tenantId: 't-1',
  code: 'CNC-01',
  name: 'CNC Mill 1',
  criticality: 'A',
  status: 'OPERATIONAL',
  createdAt: '2026-01-01T00:00:00Z',
  version: 0,
};

describe('AssetsTreeView', () => {
  it('creates sites, asset models, assets and displays printable QR SVG label', async () => {
    const onRefresh = vi.fn().mockResolvedValue(undefined);
    const onError = vi.fn();

    const siteSpy = vi.spyOn(cmmsApi, 'createSite').mockResolvedValue({
      id: 's-1',
      tenantId: 't-1',
      name: 'Plant QRO',
      createdAt: '2026-01-01T00:00:00Z',
    });
    const modelSpy = vi.spyOn(cmmsApi, 'createAssetModel').mockResolvedValue({
      id: 'm-1',
      tenantId: 't-1',
      manufacturer: 'Engel',
      model: '350T',
      createdAt: '2026-01-01T00:00:00Z',
    });
    const assetSpy = vi.spyOn(cmmsApi, 'createAsset').mockResolvedValue(ASSET);
    vi.spyOn(cmmsApi, 'getAssetQrSvg').mockResolvedValue('<svg><text>CNC-01</text></svg>');

    render(<AssetsTreeView sites={[]} models={[]} assets={[ASSET]} onRefresh={onRefresh} onError={onError} />);

    fireEvent.change(screen.getByPlaceholderText('Plant site name'), { target: { value: 'Plant QRO' } });
    fireEvent.click(screen.getByText('Add Site'));
    await waitFor(() => expect(siteSpy).toHaveBeenCalledWith('Plant QRO'));

    fireEvent.change(screen.getByPlaceholderText('Manufacturer'), { target: { value: 'Engel' } });
    fireEvent.change(screen.getByPlaceholderText('Model'), { target: { value: '350T' } });
    fireEvent.click(screen.getByText('Add Model'));
    await waitFor(() => expect(modelSpy).toHaveBeenCalledWith('Engel', '350T'));

    fireEvent.change(screen.getByPlaceholderText('Code'), { target: { value: 'CNC-02' } });
    fireEvent.change(screen.getByPlaceholderText('Asset name'), { target: { value: 'CNC Mill 2' } });
    fireEvent.click(screen.getByText('Create Asset'));
    await waitFor(() => expect(assetSpy).toHaveBeenCalled());

    fireEvent.click(screen.getByText('QR SVG'));
    await waitFor(() => expect(screen.getByTestId('qr-preview')).toBeTruthy());
  });
});
