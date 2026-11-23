/** Product image rules, the same as the catalog service's (PUT /products/{id}/image). */
export const MAX_IMAGE_BYTES = 5 * 1024 * 1024;

export const ACCEPTED_IMAGE_TYPES = ['image/jpeg', 'image/png', 'image/webp'] as const;
export type AcceptedImageType = (typeof ACCEPTED_IMAGE_TYPES)[number];

/**
 * A quick check before uploading, so the admin hears about a wrong file at once. It reads the
 * type the browser guessed from the file name, so it is only a convenience: the server checks the
 * real bytes and has the final word.
 */
export function checkImageFile(file: File): string | null {
  if (!(ACCEPTED_IMAGE_TYPES as readonly string[]).includes(file.type)) {
    return 'Choose a JPEG, PNG or WebP image.';
  }
  if (file.size > MAX_IMAGE_BYTES) {
    return 'The image must be 5 MB or smaller.';
  }
  return null;
}

/**
 * The real type, from the first bytes of the file (the same rule as the server). Used by the demo
 * backend; never trust a file name or a browser's guess on the server side.
 */
export function detectImageType(bytes: Uint8Array): AcceptedImageType | null {
  const at = (offset: number, ...expected: number[]) =>
    bytes.length >= offset + expected.length && expected.every((b, i) => bytes[offset + i] === b);
  if (at(0, 0xff, 0xd8, 0xff)) return 'image/jpeg';
  if (at(0, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)) return 'image/png';
  if (at(0, 0x52, 0x49, 0x46, 0x46) && at(8, 0x57, 0x45, 0x42, 0x50)) return 'image/webp';
  return null;
}
