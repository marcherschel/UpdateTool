package updatetool.common.externalapis;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.Objects;
import org.tinylog.Logger;
import com.google.gson.Gson;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import updatetool.common.HttpRunner;
import updatetool.common.KeyValueStore;
import updatetool.common.Redact;
import updatetool.common.Utility;
import updatetool.common.DatabaseSupport.LibraryType;
import updatetool.common.HttpRunner.Converter;
import updatetool.common.HttpRunner.Handler;
import updatetool.common.HttpRunner.HttpCodeHandler;
import updatetool.common.HttpRunner.RunnerResult;
import updatetool.imdb.ImdbDatabaseSupport.ImdbMetadataResult;
import updatetool.imdb.ImdbUtility;

/**
 * TMDB API v3 endpoints. Authenticates either with a v3 API key (query parameter) or with the
 * v4 API Read Access Token (Authorization: Bearer), which TMDB accepts on every v3 endpoint.
 */
public class TmdbApiV3 extends AbstractApi implements TmdbApi {
    private static final String BASE_URL = "https://api.themoviedb.org/3";
    private static final long MAX_RATE_LIMIT_WAIT_SECONDS = 10;
    private final String apiKey;
    private final boolean bearer;
    private final KeyValueStore cacheTv, cacheMovie, blacklistTv, blacklistMovie, cacheEpisode, blacklistEpisode;
    private final HttpRunner<String, UnmarshalMovie, ImdbMetadataResult> runnerMovie;
    private final HttpRunner<String, UnmarshalSeries, ImdbMetadataResult> runnerSeries;
    private final HttpRunner<String, UnmarshalSeries, ImdbMetadataResult> runnerNewAgentEpisode;

    @SuppressFBWarnings("DM_EXIT")
    public TmdbApiV3(String apiKey, KeyValueStore cacheTv, KeyValueStore cacheMovie, KeyValueStore blacklistTv, KeyValueStore blacklistMovie,
            KeyValueStore cacheEpisode, KeyValueStore blacklistEpisode) {
        this.apiKey = apiKey.trim();
        this.bearer = isReadAccessToken(this.apiKey);
        this.cacheTv = cacheTv;
        this.cacheMovie = cacheMovie;
        this.blacklistTv = blacklistTv;
        this.blacklistMovie = blacklistMovie;
        this.cacheEpisode = cacheEpisode;
        this.blacklistEpisode = blacklistEpisode;

        Logger.info("Testing TMDB {}: {}", bearer ? "API Read Access Token (v4, used on v3 endpoints)" : "API key (v3)", Redact.secret(apiKey));
        try {
            var response = tmdbId2imdbId("550");
            if(response.statusCode() != 200) {
                Logger.error("API Test failed: Code " + response.statusCode());
                Logger.error("Payload: {}", Redact.text(response.body()));
                Logger.error("Key available under: https://www.themoviedb.org/settings/api (either the API Key or the API Read Access Token)");
                System.exit(-1);
            }
        } catch(Exception e) {
            throw Utility.rethrow(e);
        }
        Logger.info("Test passed. API Key is valid.");

        var gson = new Gson();
        Converter<String, UnmarshalMovie> converterMovie = resp -> Objects.requireNonNull(
                gson.fromJson(resp.body(), UnmarshalMovie.class),
                "TMDB API (v3) returned null response object. API broken or changed?");

        Handler<String, UnmarshalMovie, ImdbMetadataResult> handlerMovie = (resp, res, payload) -> {
            if(res.imdb_id == null || res.imdb_id.isBlank()) {
                Logger.warn("TMDB Movie item (v3) {} with id {} does not have an IMDB id associated.", res.title, payload.extractedId);
                blacklistMovie.cache(payload.extractedId, "");
                return RunnerResult.ofSuccess(res);
            }

            cacheMovie.cache(payload.extractedId, res.imdb_id);
            payload.imdbId = res.imdb_id;
            payload.resolved = true;

            return RunnerResult.ofSuccess(res);
        };

        Handler<String, UnmarshalMovie, ImdbMetadataResult> handler404movie = (resp, res, payload) -> {
            blacklistMovie.cache(payload.extractedId, "");
            return RunnerResult.ofSuccess(res);
        };

        this.runnerMovie = new HttpRunner<>(converterMovie,
                HttpCodeHandler.of(Map.of(200, handlerMovie, 404, handler404movie, 429, rateLimited()), handlerMovie),
                "TMDB API (Movie) (v3)",
                3);

        Converter<String, UnmarshalSeries> converterSeries = res -> Objects.requireNonNull(gson.fromJson(res.body(), UnmarshalSeries.class));

        Handler<String, UnmarshalSeries, ImdbMetadataResult> handlerSeries = (resp, res, payload) -> {
            if(res.imdb_id == null || res.imdb_id.isBlank()) {
                Logger.warn("TMDB TV Show item (v3) {} with id {} does not have an IMDB id associated. [{}]", payload.title, payload.extractedId, res.status_message);
                blacklistTv.cache(payload.extractedId, "");
                return RunnerResult.ofSuccess(res);
            }
            cacheTv.cache(payload.extractedId, res.imdb_id);
            payload.imdbId = res.imdb_id;
            payload.resolved = true;
            return RunnerResult.ofSuccess(res);
        };

        Handler<String, UnmarshalSeries, ImdbMetadataResult> handler404 = (resp, res, payload) -> {
            blacklistTv.cache(payload.extractedId, "");
            return RunnerResult.ofSuccess(res);
        };

        this.runnerSeries = new HttpRunner<>(converterSeries, HttpCodeHandler.of(Map.of(
                    200, handlerSeries, 404, handler404, 429, rateLimited())) ,"TMDB API (TV Show) (v3)", 3);

        // New agent episodes: payload.extractedId is the episode's own TMDB id (Plex's tmdb:// tag). The lookup goes by
        // show/season/episode number, so it is only trusted if TMDB answers with that very episode: Plex numbers
        // some shows differently (DVD or absolute order), and the IMDB id of another episode would be a wrong rating.
        Handler<String, UnmarshalSeries, ImdbMetadataResult> handlerEpisode = (resp, res, payload) -> {
            if(res.id == null || !payload.extractedId.equals(Long.toString(res.id))) {
                Logger.warn("TMDB TV Show episode (v3) {} with id {} was numbered differently by Plex and TMDB (TMDB returned episode {}). Skipped to not write a wrong rating.",
                        payload.title, payload.extractedId, res.id);
                blacklistEpisode.cache(payload.extractedId, "");
                return RunnerResult.ofSuccess(res);
            }
            if(res.imdb_id == null || res.imdb_id.isBlank()) {
                Logger.warn("TMDB TV Show episode (v3) {} with id {} does not have an IMDB id associated (yet).", payload.title, payload.extractedId);
                blacklistEpisode.cache(payload.extractedId, "");
                return RunnerResult.ofSuccess(res);
            }
            cacheEpisode.cache(payload.extractedId, res.imdb_id);
            payload.imdbId = res.imdb_id;
            payload.resolved = true;
            return RunnerResult.ofSuccess(res);
        };

        Handler<String, UnmarshalSeries, ImdbMetadataResult> handlerEpisode404 = (resp, res, payload) -> {
            blacklistEpisode.cache(payload.extractedId, "");
            return RunnerResult.ofSuccess(res);
        };

        this.runnerNewAgentEpisode = new HttpRunner<>(converterSeries, HttpCodeHandler.of(Map.of(
                200, handlerEpisode, 404, handlerEpisode404, 429, rateLimited())), "TMDB API (TV Show Episode) (v3)", 3);
    }

    /** The v4 API Read Access Token is a JWT; a v3 API key is 32 hex characters. */
    private static boolean isReadAccessToken(String key) {
        return key.startsWith("eyJ") && key.chars().filter(c -> c == '.').count() == 2;
    }

    /** HTTP 429: wait as long as TMDB asks (capped) and report a failure, so the runner tries again. */
    private static <R> Handler<String, R, ImdbMetadataResult> rateLimited() {
        return (resp, res, payload) -> {
            long wait = Math.min(Math.max(resp.headers().firstValueAsLong("Retry-After").orElse(1), 1), MAX_RATE_LIMIT_WAIT_SECONDS);
            Logger.warn("TMDB API rate limit hit. Waiting {}s before trying again...", wait);
            try {
                Thread.sleep(wait * 1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return RunnerResult.ofFailure(res);
        };
    }

    private static class UnmarshalMovie {
        public final String imdb_id = null, title = null;
    }

    private static class UnmarshalSeries {
        public final Long id = null;
        public final String imdb_id = null, status_message = null;
    }

    private HttpRequest request(String path) {
        if(bearer) {
            return HttpRequest.newBuilder(URI.create(BASE_URL + path))
                    .header("Authorization", "Bearer " + apiKey)
                    .GET()
                    .build();
        }
        return get(BASE_URL + path + (path.contains("?") ? "&" : "?") + "api_key=" + apiKey);
    }

    private HttpResponse<String> tmdbId2imdbId(String tmdbId) throws IOException, InterruptedException {
        return send(request(String.format("/movie/%s", tmdbId)));
    }

    private HttpResponse<String> seriesImdbId(String seriesId) {
        try {
            return send(request(String.format("/tv/%s/external_ids", seriesId)));
        } catch (IOException | InterruptedException e) {
            throw Utility.rethrow(e);
        }
    }

    private HttpResponse<String> episodeImdbId(String seriesId, Object season, Object episode) {
        try {
            return send(request(String.format("/tv/%s/season/%s/episode/%s/external_ids", seriesId, season, episode)));
        } catch (IOException | InterruptedException e) {
            throw Utility.rethrow(e);
        }
    }

    @Override
    public void resolveImdbIdForItem(ImdbMetadataResult result) {
        if(result.type == LibraryType.MOVIE) {
            result.extractedId = ImdbUtility.extractId(ImdbUtility.NUMERIC, result.guid);
            if(result.extractedId == null) {
                Logger.error("Item: {} is detected as TMDB (v3) but has no id. (guid={})", result.title, result.guid);
                return;
            }

            var lookup = cacheMovie.lookup(result.extractedId);
            if(lookup != null) {
                result.imdbId = lookup;
                result.resolved = true;
                return;
            }

            if(blacklistMovie.lookup(result.extractedId) != null)
                return;

            runnerMovie.run(() -> tmdbId2imdbId(result.extractedId), result);
        } else {
            // Legacy TMDB agent: guids are <show>, <show>/<season> or <show>/<season>/<episode>
            result.extractedId = ImdbUtility.extractId(ImdbUtility.TVDB_TMDB_SERIES_MATCHING, result.guid);
            if(result.extractedId == null) {
                Logger.warn("Item: {} is detected as TMDB TV Show (v3) but has no id. (guid={})", result.title, result.guid);
                return;
            }

            var lookup = cacheTv.lookup(result.extractedId);
            if(lookup != null) {
                result.imdbId = lookup;
                result.resolved = true;
                return;
            }

            if(blacklistTv.lookup(result.extractedId) != null)
                return;

            String[] parts = result.extractedId.split("/");
            switch(categorize(result.extractedId)) {
                case 0:
                    runnerSeries.run(() -> seriesImdbId(parts[0]), result);
                    break;
                case 1:
                    // Seasons: If ever added to IMDB could be implemented here
                    return;
                case 2:
                    runnerSeries.run(() -> episodeImdbId(parts[0], parts[1], parts[2]), result);
                    break;
                default:
                    throw new UnsupportedOperationException();
            }
        }
    }

    @Override
    public void resolveNewAgentShow(ImdbMetadataResult result, String showId) {
        result.extractedId = showId;

        var lookup = cacheTv.lookup(showId);
        if(lookup != null) {
            result.imdbId = lookup;
            result.resolved = true;
            return;
        }

        if(blacklistTv.lookup(showId) != null)
            return;

        runnerSeries.run(() -> seriesImdbId(showId), result);
    }

    @Override
    public void resolveNewAgentEpisode(ImdbMetadataResult result, String showId, int season, int episode, String episodeId) {
        result.extractedId = episodeId;

        var lookup = cacheEpisode.lookup(episodeId);
        if(lookup != null) {
            result.imdbId = lookup;
            result.resolved = true;
            return;
        }

        if(blacklistEpisode.lookup(episodeId) != null)
            return;

        runnerNewAgentEpisode.run(() -> episodeImdbId(showId, season, episode), result);
    }

    private int categorize(String tmdbId) {
        if(ImdbUtility.TVDB_TMDB_EPISODE.matcher(tmdbId).find())
            return 2;
        if(ImdbUtility.TVDB_TMDB_SEASON.matcher(tmdbId).find())
            return 1;
        if(ImdbUtility.TVDB_TMDB_SERIES.matcher(tmdbId).find())
            return 0;
        throw new IllegalArgumentException("This should never happen! Input was: " + tmdbId);
    }

    @Override
    public ApiVersion version() {
        return bearer ? ApiVersion.TMDB_V4 : ApiVersion.TMDB_V3;
    }
}
