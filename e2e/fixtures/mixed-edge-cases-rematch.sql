-- Applied between two runs: Plex corrected the IMDb id of item 62 (tt0087800 -> tt0071562).
BEGIN;
UPDATE taggings SET tag_id = (SELECT id FROM tags WHERE tag = 'imdb://tt0071562' AND tag_type = 314)
    WHERE metadata_item_id = 62 AND tag_id = (SELECT id FROM tags WHERE tag = 'imdb://tt0087800' AND tag_type = 314);
COMMIT;
