import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError, cmmsApi, readCsrfToken } from './client';

describe('cmmsApi client & CSRF handling', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
  });

  it('attaches X-XSRF-TOKEN on mutating requests and omits it on GET', async () => {
    document.cookie = 'XSRF-TOKEN=csrf-secret-123; path=/';
    expect(readCsrfToken()).toBe('csrf-secret-123');

    const mockFetch = vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      headers: { get: () => 'application/json' },
      json: async () => ({ items: [], limit: 50 }),
    });
    vi.stubGlobal('fetch', mockFetch);

    await cmmsApi.listAssets();
    expect(mockFetch.mock.calls[0][1].headers['X-XSRF-TOKEN']).toBeUndefined();

    await cmmsApi.createSite('Monterrey Plant');
    expect(mockFetch.mock.calls[1][1].headers['X-XSRF-TOKEN']).toBe('csrf-secret-123');
  });

  it('throws typed ApiError with RFC 9457 Problem Details on non-2xx responses', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
        status: 409,
        json: async () => ({ title: 'Domain Conflict', detail: 'Invalid transition', status: 409 }),
      }),
    );

    await expect(cmmsApi.transitionWorkOrder('wo-1', { to: 'CLOSED' }, 'idem-1')).rejects.toMatchObject({
      status: 409,
      message: 'Invalid transition',
    });
    expect(new ApiError(404).message).toBe('HTTP 404');
  });

  it('handles SVG text responses for QR labels and 204 responses', async () => {
    const mockFetch = vi
      .fn()
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        headers: { get: () => 'image/svg+xml' },
        text: async () => '<svg>QR</svg>',
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 204,
        headers: { get: () => 'application/json' },
      });
    vi.stubGlobal('fetch', mockFetch);

    const svg = await cmmsApi.getAssetQrSvg('a-1');
    expect(svg).toBe('<svg>QR</svg>');
    await cmmsApi.listPartMovements('p-1');
  });
});
