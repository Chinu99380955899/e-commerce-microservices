import { describe, expect, it } from 'vitest';
import { checkImageFile, detectImageType, MAX_IMAGE_BYTES } from './images';

const PNG = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 0x0d]);

describe('image rules', () => {
  it('accepts JPEG, PNG and WebP files up to 5 MB', () => {
    expect(checkImageFile(new File([PNG], 'a.png', { type: 'image/png' }))).toBeNull();
    expect(checkImageFile(new File(['x'], 'a.jpg', { type: 'image/jpeg' }))).toBeNull();
    expect(checkImageFile(new File(['x'], 'a.webp', { type: 'image/webp' }))).toBeNull();
  });

  it('refuses other types and files over the limit', () => {
    expect(checkImageFile(new File(['GIF89a'], 'a.gif', { type: 'image/gif' }))).toMatch(
      /JPEG, PNG or WebP/,
    );
    expect(checkImageFile(new File(['<svg/>'], 'a.svg', { type: 'image/svg+xml' }))).toMatch(
      /JPEG, PNG or WebP/,
    );
    const big = new File([new Uint8Array(MAX_IMAGE_BYTES + 1)], 'big.png', { type: 'image/png' });
    expect(checkImageFile(big)).toMatch(/5 MB/);
  });

  it('detects the real type from the first bytes, whatever the name says', () => {
    expect(detectImageType(PNG)).toBe('image/png');
    expect(detectImageType(new Uint8Array([0xff, 0xd8, 0xff, 0xe0]))).toBe('image/jpeg');
    expect(detectImageType(new TextEncoder().encode('RIFF\x24\x00\x00\x00WEBPVP8 '))).toBe(
      'image/webp',
    );
    expect(detectImageType(new TextEncoder().encode('<html><script>alert(1)</script>'))).toBeNull();
    expect(detectImageType(new Uint8Array())).toBeNull();
  });
});
