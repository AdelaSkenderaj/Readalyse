-- Set when a book is no longer in Gutenberg's catalog. Books are never deleted: shelves, ratings and
-- reading progress refer to them.
ALTER TABLE book ADD COLUMN withdrawn_at timestamp with time zone;
