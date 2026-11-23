-- Step 4.6: one image per product, stored in S3.
-- The row keeps only the object key (products/<product id>/<random id>.png), never a URL:
-- URLs are signed fresh when a response is built, and they expire.
ALTER TABLE products ADD COLUMN image_key VARCHAR(255);
