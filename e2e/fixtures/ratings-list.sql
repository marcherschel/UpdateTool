-- Plex's ratings list (Plex >= 1.43 / Plex Web 4.160): one taggings row per rating source, tags.tag_type 316,
-- tags.tag = the source's image, taggings.text = the value. Shaped like what Plex Media Server 1.43.6 writes.
-- Applied on top of mixed.sql + mixed-modern.sql. Every IMDb value is wrong (1.1) so a run must rewrite it.
BEGIN;
INSERT INTO tags (id, tag, tag_type, created_at, updated_at, extra_data) VALUES
  (990001, 'imdb://image.rating', 316, 1798238838, 1798238838, '{"at:type":"audience","url":"at%3Atype=audience"}'),
  (990002, 'rottentomatoes://image.rating.ripe', 316, 1798238838, 1798238838, '{"at:type":"critic","url":"at%3Atype=critic"}'),
  (990003, 'rottentomatoes://image.rating.upright', 316, 1798238838, 1798238838, '{"at:type":"audience","url":"at%3Atype=audience"}'),
  (990004, 'themoviedb://image.rating', 316, 1798238838, 1798238838, '{"at:type":"audience","url":"at%3Atype=audience"}');
INSERT INTO taggings (metadata_item_id, tag_id, "index", text, created_at) VALUES
  -- imdb-tag movie: all four sources
  (12, 990001, 0, '1.1', 1798238840), (12, 990002, 1, '8.3', 1798238840), (12, 990003, 2, '8.5', 1798238840), (12, 990004, 3, '8.3', 1798238840),
  -- imdb-tag movie: no IMDb entry
  (16, 990002, 0, '9.0', 1798238840), (16, 990004, 1, '7.9', 1798238840),
  -- imdb-tag movie: IMDb only
  (59, 990001, 0, '1.1', 1798238840),
  -- new agent show and episode
  (39153, 990001, 0, '1.1', 1798238840), (39153, 990002, 1, '9.6', 1798238840), (39153, 990004, 2, '9.0', 1798238840),
  (39155, 990001, 0, '1.1', 1798238840), (39155, 990004, 1, '8.5', 1798238840),
  -- tmdb-only movie: not processed without a TMDB key, must stay as it is
  (184, 990001, 0, '1.1', 1798238840), (184, 990004, 1, '6.1', 1798238840);
COMMIT;
