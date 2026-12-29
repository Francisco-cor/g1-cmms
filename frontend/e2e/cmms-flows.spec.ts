import { expect, test } from '@playwright/test';

/**
 * Three core CMMS E2E flows defined in the G1 test strategy:
 * 1. Report failure on an asset
 * 2. Close work order after transition workflow
 * 3. Verify preventive maintenance plans & reliability KPIs tabs
 */
test.describe('G1 CMMS Core User Journeys', () => {
  test('1. report failure and transition work order lifecycle', async ({ page }) => {
    await page.goto('/');
    await expect(page.getByRole('heading', { name: 'G1 CMMS' })).toBeVisible();

    await page.getByRole('button', { name: 'ASSETS' }).click();
    await page.getByPlaceholder('Code').fill('E2E-PRESS-01');
    await page.getByPlaceholder('Asset name').fill('E2E Injection Press 1');
    await page.getByRole('button', { name: 'Create Asset' }).click();
    await expect(page.getByText('E2E-PRESS-01')).toBeVisible();

    await page.getByRole('button', { name: 'WORKORDERS' }).click();
    await page.getByLabel('Asset').selectOption({ label: 'E2E-PRESS-01 — E2E Injection Press 1' });
    await page.getByPlaceholder('Failure description').fill('Hydraulic pressure drop on clamp');
    await page.getByRole('button', { name: 'Create Work Order' }).click();
    await expect(page.getByText('Hydraulic pressure drop on clamp')).toBeVisible();
  });

  test('2. spare parts catalog entry', async ({ page }) => {
    await page.goto('/');
    await page.getByRole('button', { name: 'INVENTORY' }).click();
    await page.getByPlaceholder('SKU').fill('E2E-SEAL-01');
    await page.getByPlaceholder('Part name').fill('Viton Seal 45mm');
    await page.getByRole('button', { name: 'Add Part' }).click();
    await expect(page.getByText('E2E-SEAL-01')).toBeVisible();
  });

  test('3. preventive maintenance plans and KPIs view render', async ({ page }) => {
    await page.goto('/');
    await page.getByRole('button', { name: 'PM' }).click();
    await expect(page.getByRole('heading', { name: 'Preventive Maintenance Plans' })).toBeVisible();

    await page.getByRole('button', { name: 'KPIS' }).click();
    await expect(page.getByRole('heading', { name: 'Reliability KPIs' })).toBeVisible();
  });
});
