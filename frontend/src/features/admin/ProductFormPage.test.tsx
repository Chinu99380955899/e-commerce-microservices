import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderAt } from '../../test/utils';
import { server } from '../../mocks/server';
import { getProduct, uploadProductImage } from '../../api/products';
import type * as ProductsApi from '../../api/products';
import { ProductFormPage } from './ProductFormPage';

// The upload call itself is stubbed: in jsdom, a multipart body cannot travel through Node's fetch to
// the mock server (jsdom's File and Node's fetch do not mix). A real browser has no such problem, and
// the real multipart request is covered by the catalog service's integration tests.
vi.mock('../../api/products', async (importOriginal) => {
  const actual = await importOriginal<typeof ProductsApi>();
  return { ...actual, uploadProductImage: vi.fn() };
});

/** A seeded demo product, and the first bytes of a PNG (enough for the type check). */
const SEED_PRODUCT_ID = '0b9a7c1e-0003-4c3a-9a10-000000000003';
const PNG = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 0x0d]);

async function fillValidProduct(user: ReturnType<typeof userEvent.setup>, sku: string) {
  await user.type(screen.getByLabelText(/^SKU/), sku);
  await user.type(screen.getByLabelText(/^Name/), 'Test Lamp');
  await user.type(screen.getByLabelText(/^Description/), 'A small lamp for the desk.');
  await user.selectOptions(screen.getByLabelText(/^Category/), 'home');
  await user.type(screen.getByLabelText(/^Price/), '999');
  await user.type(screen.getByLabelText(/^Stock quantity/), '12');
}

describe('ProductFormPage (admin)', () => {
  it('shows the backend validation messages for empty required fields', async () => {
    const user = userEvent.setup();
    renderAt(<ProductFormPage />, { route: '/admin/products/new', as: 'ravi' });
    await user.click(await screen.findByRole('button', { name: 'Create product' }));
    expect((await screen.findAllByText('must not be blank')).length).toBeGreaterThan(0);
  });

  it('shows the duplicate-SKU error from a 409 on the SKU field', async () => {
    const user = userEvent.setup();
    renderAt(<ProductFormPage />, { route: '/admin/products/new', as: 'ravi' });
    await fillValidProduct(user, 'AUD-ANC-100');
    await user.click(screen.getByRole('button', { name: 'Create product' }));
    expect(
      await screen.findByText('This SKU is already used by another product'),
    ).toBeInTheDocument();
    expect(screen.getByLabelText(/^SKU/)).toHaveAttribute('aria-invalid', 'true');
  });

  it('maps field errors from a 400 response onto the matching fields', async () => {
    const user = userEvent.setup();
    server.use(
      http.post('*/api/v1/products', () =>
        HttpResponse.json(
          {
            type: 'https://auramart.dev/problems/validation-error',
            title: 'Validation failed',
            status: 400,
            detail: 'One or more fields are invalid.',
            errors: { name: 'size must be between 0 and 200' },
          },
          { status: 400, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    renderAt(<ProductFormPage />, { route: '/admin/products/new', as: 'ravi' });
    await fillValidProduct(user, 'TST-LMP-001');
    await user.click(screen.getByRole('button', { name: 'Create product' }));
    expect(await screen.findByText('size must be between 0 and 200')).toBeInTheDocument();
    expect(screen.getByLabelText(/^Name/)).toHaveAttribute('aria-invalid', 'true');
  });

  it('uploads the chosen image and shows the returned one straight away', async () => {
    const user = userEvent.setup();
    const withImage = {
      ...(await getProduct(SEED_PRODUCT_ID)),
      imageUrl: 'https://images.test/lamp.png',
      updatedAt: new Date().toISOString(),
    };
    // After the (stubbed) upload, the mock server answers with the image too, as the real one would.
    let uploaded = false;
    vi.mocked(uploadProductImage).mockImplementation(() => {
      uploaded = true;
      return Promise.resolve(withImage);
    });
    server.use(
      http.get('*/api/v1/products/:id', () =>
        uploaded ? HttpResponse.json(withImage) : undefined,
      ),
    );
    renderAt(<ProductFormPage />, {
      route: `/admin/products/${SEED_PRODUCT_ID}/edit`,
      path: '/admin/products/:id/edit',
      as: 'ravi',
    });
    const file = new File([PNG], 'lamp.png', { type: 'image/png' });
    await user.upload(await screen.findByLabelText('Product image'), file);

    expect(uploadProductImage).toHaveBeenCalledWith(SEED_PRODUCT_ID, file);
    // The photo is a real <img> with alt text; the illustration it replaces is not.
    expect(await screen.findByAltText(/.+/)).toHaveAttribute('src', 'https://images.test/lamp.png');
    expect(await screen.findByRole('button', { name: 'Remove image' })).toBeInTheDocument();
  });

  it('refuses a file that is not a JPEG, PNG or WebP image without uploading it', async () => {
    // applyAccept: false lets the test pick a file the input's accept list would normally hide.
    const user = userEvent.setup({ applyAccept: false });
    vi.mocked(uploadProductImage).mockClear();
    renderAt(<ProductFormPage />, {
      route: `/admin/products/${SEED_PRODUCT_ID}/edit`,
      path: '/admin/products/:id/edit',
      as: 'ravi',
    });
    const input = await screen.findByLabelText('Product image');
    await user.upload(input, new File(['GIF89a'], 'anim.gif', { type: 'image/gif' }));

    expect(await screen.findByText('Choose a JPEG, PNG or WebP image.')).toBeInTheDocument();
    expect(uploadProductImage).not.toHaveBeenCalled();
  });

  it('creates a product and returns to the product list', async () => {
    const user = userEvent.setup();
    renderAt(<ProductFormPage />, { route: '/admin/products/new', as: 'ravi' });
    await fillValidProduct(user, 'TST-LMP-002');
    await user.click(screen.getByRole('button', { name: 'Create product' }));
    await waitFor(() => {
      expect(screen.getByTestId('location')).toHaveTextContent('/admin/products');
    });
  });
});
