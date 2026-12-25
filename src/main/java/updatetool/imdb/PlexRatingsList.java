package updatetool.imdb;

import static updatetool.common.Utility.areEqualDouble;
import updatetool.Globals;
import updatetool.common.Capabilities;
import updatetool.imdb.ImdbDatabaseSupport.ImdbMetadataResult;

/**
 * Plex's ratings list: one taggings row per rating source (tags.tag_type 316, tags.tag = the source's image,
 * taggings.text = the value). Plex Web 4.160+ shows every entry of it, next to the rating UpdateTool writes
 * into metadata_items. Plex rewrites the list on every metadata refresh.
 *
 * Always: the IMDb entry gets the same rating as the item. With IMDB_RATINGS_ONLY: the other entries
 * (Rotten Tomatoes, TMDB, ...) are removed, and an IMDb entry is added if the list had none.
 */
public final class PlexRatingsList {
    public static final int TAG_TYPE = 316;
    public static final String IMDB = "imdb://image.rating";

    private PlexRatingsList() {}

    public static boolean imdbOnly() {
        return ImdbDockerImplementation.checkCapability(Capabilities.IMDB_RATINGS_ONLY);
    }

    public static boolean needsUpdate(ImdbMetadataResult meta, double rating) {
        if(!Globals.isNewAgent(meta))
            return false;
        if(meta.imdbRatingTaggingId != null && !matches(meta.imdbRatingTagValue, rating))
            return true;
        return imdbOnly() && meta.otherRatingTags;
    }

    /** SQL (Plex SQLite and JDBC alike) that brings the item's ratings list in line with {@code rating}; empty if nothing to do. */
    public static String statements(ImdbMetadataResult item, double rating) {
        if(!Globals.isNewAgent(item))
            return "";

        StringBuilder sb = new StringBuilder();
        String value = Double.toString(rating);

        if(item.imdbRatingTaggingId != null && !matches(item.imdbRatingTagValue, rating)) {
            sb.append(String.format("UPDATE taggings SET text = '%s' WHERE id = %d;%n", value, item.imdbRatingTaggingId));
        }

        if(imdbOnly() && item.otherRatingTags) {
            sb.append(String.format("DELETE FROM taggings WHERE metadata_item_id = %d AND tag_id IN (SELECT id FROM tags WHERE tag_type = %d AND tag != '%s');%n",
                    item.id, TAG_TYPE, IMDB));
            if(item.imdbRatingTaggingId == null) {
                // Plex's shared IMDb rating tag; if no item in the database has an IMDb rating yet, there is none and nothing is added.
                sb.append(String.format("INSERT INTO taggings (metadata_item_id, tag_id, \"index\", text, created_at) "
                        + "SELECT %d, id, 0, '%s', strftime('%%s', 'now') FROM tags WHERE tag_type = %d AND tag = '%s' ORDER BY id LIMIT 1;%n",
                        item.id, value, TAG_TYPE, IMDB));
            }
        }

        return sb.toString();
    }

    private static boolean matches(String text, double rating) {
        try {
            return text != null && areEqualDouble(Double.parseDouble(text.trim()), rating, 3);
        } catch(NumberFormatException e) {
            return false;
        }
    }
}
