import { useRef, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { Trash2 } from 'lucide-react';
import { deleteProductImage, productKeys, uploadProductImage } from '../../api/products';
import { ApiError } from '../../api/client';
import type { Product } from '../../api/schemas';
import { ACCEPTED_IMAGE_TYPES, checkImageFile } from '../../lib/images';
import { toast } from '../../lib/toast';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Status';
import { ProductArt } from '../../components/ui/ProductArt';

/**
 * The product image on the admin edit page. It is managed apart from the form: choosing a file
 * uploads it at once (PUT /products/{id}/image), while the form fields wait for "Save changes".
 */
export function ProductImageCard({ product }: { product: Product }) {
  const queryClient = useQueryClient();
  const inputRef = useRef<HTMLInputElement>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState<'upload' | 'remove' | null>(null);

  /**
   * An image change also changes the product's updatedAt. Putting the returned product in the cache
   * at once moves the form's expectedUpdatedAt on, so the next "Save changes" is not refused as a
   * conflict with our own upload.
   */
  const refresh = async (updated?: Product) => {
    if (updated) queryClient.setQueryData(productKeys.detail(product.id), updated);
    await queryClient.invalidateQueries({ queryKey: productKeys.all });
  };

  const fail = (title: string, err: unknown) => {
    const message = err instanceof ApiError ? err.message : 'Please try again.';
    setError(message);
    toast.error(title, message);
  };

  const upload = async (file: File) => {
    const problem = checkImageFile(file);
    if (problem) {
      setError(problem);
      return;
    }
    setError(null);
    setBusy('upload');
    try {
      await refresh(await uploadProductImage(product.id, file));
      toast.success('Image uploaded', `${product.name} now has a photo.`);
    } catch (err) {
      fail('Could not upload the image', err);
    } finally {
      setBusy(null);
      // Clear the input, so choosing the same file again still triggers an upload.
      if (inputRef.current) inputRef.current.value = '';
    }
  };

  const remove = async () => {
    setError(null);
    setBusy('remove');
    try {
      await deleteProductImage(product.id);
      await refresh();
      toast.success('Image removed', `${product.name} shows its illustration again.`);
    } catch (err) {
      fail('Could not remove the image', err);
    } finally {
      setBusy(null);
    }
  };

  return (
    <Card className="flex flex-col gap-4 p-5 sm:flex-row sm:items-center sm:p-6">
      <ProductArt
        sku={product.sku}
        category={product.category}
        brand={product.brand}
        imageUrl={product.imageUrl}
        className="w-full shrink-0 sm:w-48"
      />
      <div className="flex flex-1 flex-col gap-2">
        <label
          htmlFor="product-image"
          className="text-sm font-medium text-slate-800 dark:text-slate-200"
        >
          Product image
        </label>
        <input
          id="product-image"
          ref={inputRef}
          type="file"
          accept={ACCEPTED_IMAGE_TYPES.join(',')}
          disabled={busy !== null}
          aria-describedby={error ? 'product-image-hint product-image-error' : 'product-image-hint'}
          aria-invalid={error ? true : undefined}
          onChange={(event) => {
            const file = event.target.files?.[0];
            if (file) void upload(file);
          }}
          className="text-sm text-slate-700 file:mr-3 file:rounded-lg file:border-0 file:bg-slate-100 file:px-3 file:py-2 file:text-sm file:font-medium dark:text-slate-300 dark:file:bg-slate-800"
        />
        <p id="product-image-hint" className="text-sm text-slate-600 dark:text-slate-400">
          JPEG, PNG or WebP, up to 5 MB. A new image replaces the current one straight away.
        </p>
        {error ? (
          <p
            id="product-image-error"
            role="alert"
            className="text-sm text-red-700 dark:text-red-400"
          >
            {error}
          </p>
        ) : null}
        <div className="flex items-center gap-3">
          {busy === 'upload' ? (
            <span className="text-sm text-slate-600 dark:text-slate-400" aria-live="polite">
              Uploading…
            </span>
          ) : null}
          {product.imageUrl ? (
            <Button
              variant="secondary"
              size="sm"
              loading={busy === 'remove'}
              disabled={busy !== null}
              icon={<Trash2 className="size-4" aria-hidden="true" />}
              onClick={() => void remove()}
            >
              Remove image
            </Button>
          ) : null}
        </div>
      </div>
    </Card>
  );
}
