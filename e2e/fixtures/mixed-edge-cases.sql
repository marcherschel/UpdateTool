-- Edge cases on top of mixed.sql, made from real items of the fixture (see mixed-edge-cases.json).
-- Every case must end up with the IMDb rating of a real, rated id.
BEGIN;
-- 1. Multi-version item: a movie with two files (e.g. 1080p + 4K) has media_item_count = 2.
UPDATE metadata_items SET media_item_count = 2 WHERE id = 12;
INSERT INTO media_items (library_section_id, section_location_id, metadata_item_id, created_at, updated_at)
    SELECT library_section_id, section_location_id, metadata_item_id, created_at, updated_at FROM media_items WHERE metadata_item_id = 12;
-- 2. Duplicate: a second item with the same guid and external ids as item 16.
CREATE TEMP TABLE dup AS SELECT * FROM metadata_items WHERE id = 16;
UPDATE dup SET id = 900016, hash = 'e2e-duplicate-of-16';
INSERT INTO metadata_items SELECT * FROM dup;
INSERT INTO taggings (metadata_item_id, tag_id, "index", created_at)
    SELECT 900016, tag_id, "index", created_at FROM taggings WHERE metadata_item_id = 16;
-- 3. Two IMDb ids: item 59 also carries an id without a rating (it does not exist), which sorts
--    after its real one, so it is the one UpdateTool resolves first.
INSERT INTO tags (tag, tag_type, created_at, updated_at) VALUES ('imdb://tt9999999999', 314, '2020-01-01 00:00:00', '2020-01-01 00:00:00');
INSERT INTO taggings (metadata_item_id, tag_id, created_at) VALUES (59, last_insert_rowid(), '2020-01-01 00:00:00');
COMMIT;
