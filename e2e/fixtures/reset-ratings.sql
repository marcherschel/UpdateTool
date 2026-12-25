-- Applied to every fixture before a run (e2e/run.sh): the sampled items still carry the ratings
-- UpdateTool wrote into the source libraries. Without them, an item only gets the expected rating
-- if this run really writes it; a skipped item can't pass by having the right value already.
UPDATE metadata_items SET rating = NULL, audience_rating = NULL WHERE metadata_type IN (1, 2, 3, 4);
