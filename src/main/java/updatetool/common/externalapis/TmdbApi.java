package updatetool.common.externalapis;

import updatetool.imdb.ImdbDatabaseSupport.ImdbMetadataResult;

public interface TmdbApi {

    /** New Plex agent show with the TMDB show id from its tmdb:// tag. */
    void resolveNewAgentShow(ImdbMetadataResult result, String showId);

    /**
     * New Plex agent episode. TMDB has no lookup by episode id, so the episode is looked up by the show's TMDB id and
     * Plex's season and episode numbers, and only accepted if TMDB answers with episodeId (the episode's tmdb:// tag).
     */
    void resolveNewAgentEpisode(ImdbMetadataResult result, String showId, int season, int episode, String episodeId);
}
