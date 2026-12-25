package updatetool.imdb;

import static updatetool.Globals.NEW_IMDB;
import static updatetool.Globals.OLD_IMDB;
import static updatetool.Globals.STRIP;
import static updatetool.Globals.isNewAgent;
import static updatetool.common.Utility.areEqualDouble;
import static updatetool.common.Utility.doubleToOneDecimalString;
import java.util.Map;
import java.util.Objects;
import org.tinylog.Logger;
import updatetool.api.ExportedRating;
import updatetool.common.Capabilities;
import updatetool.common.ExtraData;
import updatetool.imdb.ImdbDatabaseSupport.ImdbMetadataResult;

public class ImdbTransformer {

    public static boolean needsUpdate(Map.Entry<ImdbMetadataResult, ExportedRating> check) {
        var meta = check.getKey();
        var imdb = check.getValue();
        double d = 0;

        try {
            d = Double.parseDouble(Objects.requireNonNullElse(imdb.exportRating(), ""));
        } catch(NumberFormatException e) {
            if(ImdbRatingDatasetFactory.SCRAPE_DISABLED.equals(imdb.exportRating())
                    || ImdbRatingDatasetFactory.MIN_VOTES_NOT_REACHED.equals(imdb.exportRating())) {
                return false;
            }

            if(!ImdbRatingDatasetFactory.SCRAPE_FAILED.equals(imdb.exportRating())) {
                Logger.warn("Ignoring: '" + meta.title + "' with IMDB ID: " + meta.imdbId + " supplies no valid rating := '{}'", imdb.exportRating());
            }

            return false;
        }

        boolean isNewAgent = isNewAgent(meta);
        Double actualRating = isNewAgent ? meta.audienceRating : meta.rating;

        ExtraData e = ExtraData.of(meta.extraData);

        return actualRating == null
                || !areEqualDouble(actualRating, d, 3)
                || !e.contains(isNewAgent ? NEW_IMDB : OLD_IMDB)
                || e.containsAny(STRIP)
                || PlexRatingsList.needsUpdate(meta, d);
    }

    public static void updateMetadata(Map.Entry<ImdbMetadataResult, ExportedRating> target) {
        var meta = target.getKey();
        var imdb = target.getValue();
        double d = Double.parseDouble(imdb.exportRating());

        boolean isNewAgent = isNewAgent(meta);
        Double actualRating = isNewAgent ? meta.audienceRating : meta.rating;

        if(actualRating == null || !areEqualDouble(actualRating, d, 3)) {
            Logger.info("Adjust rating: " + doubleToOneDecimalString(actualRating) + " -> " + d + " for " + meta.title);

            if(isNewAgent) {
                meta.audienceRating = d;
            } else {
                meta.rating = d;
            }
        }

        ExtraData extra = ExtraData.of(meta.extraData);

        if(!ImdbDockerImplementation.checkCapability(Capabilities.DONT_STRIP_OTHER_RATING_PROVIDERS)) {
            if(extra.containsAny(STRIP)) {
                Logger.info("(Remove) Stripping useless badge data (RT, TMDB, TVDB) for: {}", meta.title);
                STRIP.forEach(p -> extra.deleteKey(p.getKey()));
            }
        }

        if(PlexRatingsList.needsUpdate(meta, d)) {
            Logger.info(PlexRatingsList.imdbOnly() && meta.otherRatingTags
                    ? "(Ratings) Keep only IMDB in Plex's ratings list for: {}" : "(Ratings) Update IMDB entry in Plex's ratings list for: {}", meta.title);
        }

        var targetBadge = isNewAgent ? NEW_IMDB : OLD_IMDB;
        if(!extra.contains(targetBadge)) {
            Logger.info("(Set) Set IMDB Badge for: {}", meta.title);
            extra.updateBadge(targetBadge.getKey(), targetBadge.getValue());
        }

        meta.extraData = extra.export();
    }

    // Cleaning required because of interesting data from TVDB
    public static String clean(String imdbId) {
        if(imdbId == null)
            return null;
        String numbers = ImdbUtility.extractId(ImdbUtility.NUMERIC, imdbId);
        return "tt"+numbers;
    }
}
