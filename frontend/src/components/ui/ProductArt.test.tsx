import { describe, expect, it } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { ProductArt } from './ProductArt';

describe('ProductArt', () => {
  it('shows the product photo when the product has an image URL', () => {
    render(
      <ProductArt
        sku="AUD-1"
        category="electronics"
        brand="Sonora"
        imageUrl="https://img.test/a.png"
      />,
    );
    expect(screen.getByAltText(/^Sonora /)).toHaveAttribute('src', 'https://img.test/a.png');
  });

  it('falls back to the illustration when the photo cannot load, for example an expired URL', () => {
    render(
      <ProductArt
        sku="AUD-1"
        category="electronics"
        brand="Sonora"
        imageUrl="https://img.test/old.png"
      />,
    );
    fireEvent.error(screen.getByAltText(/^Sonora /));
    expect(screen.getByRole('img', { name: /illustration$/ })).toBeInTheDocument();
    expect(screen.queryByAltText(/^Sonora /)).not.toBeInTheDocument();
  });

  it('draws the illustration when there is no image', () => {
    render(<ProductArt sku="AUD-1" category="electronics" brand="Sonora" imageUrl={null} />);
    expect(screen.getByRole('img', { name: /illustration$/ })).toBeInTheDocument();
    expect(screen.queryByAltText(/^Sonora /)).not.toBeInTheDocument();
  });
});
