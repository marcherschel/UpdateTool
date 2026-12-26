package updatetool.imdb.resolvement;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.tinylog.Logger;
import updatetool.api.AgentResolvementStrategy;
import updatetool.common.DatabaseSupport.LibraryType;
import updatetool.common.KeyValueStore;
import updatetool.common.externalapis.AbstractApi.ApiVersion;
import updatetool.imdb.ImdbDatabaseSupport.ImdbMetadataResult;
import updatetool.imdb.ImdbLibraryMetadata;
import updatetool.imdb.ImdbUtility;

public class NewPlexAgentToImdbResolvement implements AgentResolvementStrategy<ImdbMetadataResult> {
    private final KeyValueStore cache;
    private final TmdbToImdbResolvement fallbackTmdb;
    private final TvdbToImdbResolvement fallbackTvdb;
    private final ImdbLibraryMetadata metadata;

    public NewPlexAgentToImdbResolvement(KeyValueStore cache, TmdbToImdbResolvement fallbackTmdb, TvdbToImdbResolvement fallbackTvdb, ImdbLibraryMetadata metadata) {
        this.cache = cache;
        this.fallbackTmdb = fallbackTmdb;
        this.fallbackTvdb = fallbackTvdb;
        this.metadata = metadata;

        if(fallbackTmdb == null)
            Logger.warn("No TMDB fallback set. Will not resolve new plex agent items if they only have a TMDB id associated.");

        if(fallbackTvdb == null)
            Logger.warn("No TVDB fallback set. Will not resolve new plex agent items if they only have a TVDB id associated.");
    }

    @Override
    public boolean resolve(ImdbMetadataResult toResolve) {
        String candidateTmp = cache.lookup(toResolve.guid);

        if(candidateTmp == null) {
            Logger.error("No external id associated with guid {} ({}). Unable to process...", toResolve.guid, metadata.getFullQualifiedName(toResolve));
            return false;
        }

        int isImdb = -1, isTmdb = -1, isTvdb = -1;
        List<String> candidates = Arrays.asList(candidateTmp.split("\\|"));
        for(int i = 0; i < candidates.size(); i++) {
            if(candidates.get(i).startsWith("imdb://")) { isImdb = i; };
            if(candidates.get(i).startsWith("tmdb://")) { isTmdb = i; };
            if(candidates.get(i).startsWith("tvdb://")) { isTvdb = i; };
        }

        // IMDB ID is present
        if(isImdb > -1) {
            toResolve.imdbId = ImdbUtility.extractId(ImdbUtility.IMDB, candidates.get(isImdb));
            toResolve.imdbCandidates = candidates.stream().filter(c -> c.startsWith("imdb://"))
                    .map(c -> ImdbUtility.extractId(ImdbUtility.IMDB, c)).filter(Objects::nonNull).distinct().toList();
            return true;
        }

        if(isImdb + isTmdb + isTvdb == -3) {
            Logger.warn("Unhandled external ID in ({} => {}) = ({}). Please contact the author of the tool if you want to diagnose this further.", toResolve.type, metadata.getFullQualifiedName(toResolve), candidateTmp);
            return false;
        }

        boolean success = false;
        if(toResolve.type == LibraryType.MOVIE) {
            if(isTmdb > -1) {
                success = fallbackTmdb(toResolve, candidates.get(isTmdb));
                if(success) return true;
            }

            if(isTvdb > -1) {
                success = fallbackTvdb(toResolve, candidates.get(isTvdb));
                if(success) return true;
            }
        } else {
            if(isTvdb > -1) {
                success = fallbackTvdb(toResolve, candidates.get(isTvdb));
                if(success) return true;
            }

            if(isTmdb > -1) {
                success = fallbackTmdb(toResolve, candidates.get(isTmdb));
                if(success) return true;
            }
        }

        return success;
    }

    private boolean fallbackTmdb(ImdbMetadataResult toResolve, String candidate) {
        if(fallbackTmdb == null) {
            return false;
        }

        // New agent TV tags hold bare TMDB ids of the item's own level (show, season or episode id): never resolve them like legacy guids.
        if(toResolve.type == LibraryType.SERIES) {
            String tmdbId = ImdbUtility.extractId(ImdbUtility.NUMERIC, candidate);
            if(tmdbId == null || toResolve.seriesType == null)
                return false;

            switch(toResolve.seriesType) {
                case SERIES:
                    return fallbackTmdb.resolveNewAgentShow(toResolve, tmdbId);
                case EPISODE:
                    return fallbackTmdbEpisode(toResolve, tmdbId);
                default:
                    // Seasons: IMDB has no season ratings
                    return false;
            }
        }

        String oldGuid = toResolve.guid;
        toResolve.guid = candidate;
        boolean success = fallbackTmdb.resolve(toResolve);
        toResolve.guid = oldGuid;
        return success;
    }

    private boolean fallbackTmdbEpisode(ImdbMetadataResult episode, String episodeId) {
        var season = metadata.getTvParent(episode);
        var show = season == null ? null : metadata.getTvParent(season);

        if(show == null || episode.index == null || season.index == null) {
            Logger.debug("TMDB: Episode {} has no season/show with numbers in the library. Cannot look it up on TMDB.", metadata.getFullQualifiedName(episode));
            return false;
        }

        String showIds = cache.lookup(show.guid);
        String showId = showIds == null ? null : Arrays.stream(showIds.split("\\|"))
                .filter(c -> c.startsWith("tmdb://"))
                .map(c -> ImdbUtility.extractId(ImdbUtility.NUMERIC, c))
                .filter(Objects::nonNull)
                .findFirst().orElse(null);

        if(showId == null) {
            Logger.debug("TMDB: Show of episode {} has no TMDB id. Cannot look it up on TMDB.", metadata.getFullQualifiedName(episode));
            return false;
        }

        return fallbackTmdb.resolveNewAgentEpisode(episode, showId, season.index, episode.index, episodeId);
    }

    private boolean fallbackTvdb(ImdbMetadataResult toResolve, String candidate) {
        if(fallbackTvdb == null) {
            return false;
        }

        //TODO: TVDB v3 API is incapable of resolving this at the moment
        if(toResolve.type == LibraryType.SERIES && fallbackTvdb.getVersion() == ApiVersion.TVDB_V3)
            return false;

        String oldGuid = toResolve.guid;
        toResolve.guid = candidate;
        boolean success = fallbackTvdb.resolve(toResolve);
        toResolve.guid = oldGuid;
        return success;
    }
}
