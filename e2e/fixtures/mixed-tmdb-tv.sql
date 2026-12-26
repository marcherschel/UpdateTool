-- Plex after dropping TheTVDB (2026-12-03): the new TV agent tags shows, seasons and episodes with bare tmdb:// ids
-- of their own level only. Condor (show 39153) loses its imdb:// and tvdb:// tags, its seasons get their tmdb:// ids
-- (TMDB seasons 87192, 153247), so UpdateTool can only resolve it through TMDB.
-- Episode 75618 (S2E3, TMDB episode 2305157) is numbered as episode 2 by Plex, as for a show in DVD or absolute order:
-- TMDB answers S2E2 with episode 2305156, so the lookup must be rejected instead of writing S2E2's rating.
-- The sidecar also covers PAW Patrol (show 42581, TMDB 57532), unchanged here: episodes with tvdb:// and tmdb:// but no
-- imdb:// tag. The TVDB mock does not know them, so 42635 (S2E3) is only rated if UpdateTool goes on to TMDB after TVDB;
-- 42633, 42634 and 80411 are known to TMDB without an IMDb id (as on the real TMDB) and stay unrated.
BEGIN;
DELETE FROM taggings
    WHERE metadata_item_id IN (39153, 39154, 39155, 39156, 39157, 75615, 75616, 75617, 75618)
      AND tag_id IN (SELECT id FROM tags WHERE tag_type = 314 AND (tag LIKE 'imdb://%' OR tag LIKE 'tvdb://%'));
INSERT INTO tags (tag, tag_type, created_at, updated_at) VALUES ('tmdb://87192', 314, '2020-01-01 00:00:00', '2020-01-01 00:00:00');
INSERT INTO taggings (metadata_item_id, tag_id, "index", text, created_at, extra_data)
    VALUES (39154, (SELECT id FROM tags WHERE tag = 'tmdb://87192' AND tag_type = 314), 0, '', '2020-01-01 00:00:00', '');
INSERT INTO tags (tag, tag_type, created_at, updated_at) VALUES ('tmdb://153247', 314, '2020-01-01 00:00:00', '2020-01-01 00:00:00');
INSERT INTO taggings (metadata_item_id, tag_id, "index", text, created_at, extra_data)
    VALUES (75615, (SELECT id FROM tags WHERE tag = 'tmdb://153247' AND tag_type = 314), 0, '', '2020-01-01 00:00:00', '');
UPDATE metadata_items SET "index" = 2 WHERE id = 75618;
COMMIT;
