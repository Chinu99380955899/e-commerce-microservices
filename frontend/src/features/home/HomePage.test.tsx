import { afterEach, describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import { renderAt } from '../../test/utils';
import { server } from '../../mocks/server';
import { seedProducts } from '../../mocks/seed/products';
import { AssistantUiContext, type AssistantUi } from '../assistant/assistantUi';
import { HomePage } from './HomePage';

const assistantUi: AssistantUi = {
  open: false,
  prefill: null,
  openAssistant: () => undefined,
  setOpen: () => undefined,
};

const requestedUrls: string[] = [];
const record = ({ request }: { request: Request }) => {
  requestedUrls.push(request.url);
};

function renderHome() {
  server.events.on('request:start', record);
  renderAt(
    <AssistantUiContext.Provider value={assistantUi}>
      <HomePage />
    </AssistantUiContext.Provider>,
    { route: '/' },
  );
}

afterEach(() => {
  server.events.removeListener('request:start', record);
  requestedUrls.length = 0;
});

describe('HomePage', () => {
  it('shows each category with the product count from the categories endpoint', async () => {
    renderHome();
    const section = await screen.findByRole('region', { name: 'Shop by category' });
    const electronics = seedProducts.filter((product) => product.category === 'electronics').length;

    expect(await within(section).findByText(`${electronics} products`)).toBeInTheDocument();
    expect(requestedUrls.some((url) => url.includes('/api/v1/categories'))).toBe(true);
  });

  it('never loads the whole catalogue (no paging through every product)', async () => {
    renderHome();
    await screen.findByRole('heading', { name: 'Under ₹1,500' });
    // Wait until the budget row has asked for its one sorted page.
    await waitFor(() => {
      expect(requestedUrls.some((url) => url.includes('sort=price%2Casc'))).toBe(true);
    });

    // The old home page fetched page after page of 100 products to count and filter them itself.
    expect(requestedUrls.filter((url) => url.includes('size=100'))).toEqual([]);
  });
});
