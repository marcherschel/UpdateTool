package updatetool.imdb;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import org.sqlite.SQLiteException;
import org.tinylog.Logger;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import updatetool.Globals;
import updatetool.Main;
import updatetool.common.Capabilities;
import updatetool.common.DatabaseSupport.LibraryType;
import updatetool.common.DatabaseSupport.NewAgentSeriesType;
import updatetool.common.KeyValueStore;
import updatetool.common.SqliteDatabaseProvider;
import updatetool.common.Utility;
import updatetool.imdb.ImdbPipeline.ImdbPipelineConfiguration;

public class ImdbDatabaseSupport {
    private final SqliteDatabaseProvider provider;
    private final KeyValueStore newAgentMapping;
    private final ImdbPipelineConfiguration config;
    private final boolean isNewExtraData;

    public static class RequestedImdbMetadata {
        public List<ImdbMetadataResult> results;
        public Map<Integer, ImdbMetadataResult> mapping;

        private RequestedImdbMetadata(List<ImdbMetadataResult> results, Map<Integer, ImdbMetadataResult> mapping) {
            this.results = results;
            this.mapping = mapping;
        }
    }

    public static class ImdbMetadataResult {
        //Id will be resolved in the pipeline and not here
          public String imdbId, extractedId;
          /** Every IMDB id of a new agent item (some episodes carry 2+); fallbacks for when imdbId has no rating. */
          public List<String> imdbCandidates = List.of();
          public String title, hash;
          public Integer id, libraryId, index, parentId;
          public String extraData, guid;
          public Double rating, audienceRating;
          public boolean resolved;
          public LibraryType type;
          public NewAgentSeriesType seriesType;
          /** Plex's ratings list (see PlexRatingsList): the IMDb entry's taggings id and value, and whether other sources are listed. */
          public Integer imdbRatingTaggingId;
          public String imdbRatingTagValue;
          public boolean otherRatingTags;

          public ImdbMetadataResult() {};

          private ImdbMetadataResult(ResultSet rs, LibraryType type, Map<Integer, ImdbMetadataResult> tvHierarchicalContext) throws SQLException {
              this.type = type;
              id = rs.getInt(1);
              libraryId = rs.getInt(2);
              guid = rs.getString(3);
              title = rs.getString(4);
              extraData = rs.getString(5);
              hash = rs.getString(6);
              rating = (Double) rs.getObject(7);
              audienceRating = (Double) rs.getObject(8);
              index = (Integer) rs.getObject(9);
              seriesType = guid.startsWith("plex://episode") ? NewAgentSeriesType.EPISODE
                         : guid.startsWith("plex://season") ? NewAgentSeriesType.SEASON
                         : guid.startsWith("plex://show") ? NewAgentSeriesType.SERIES : null;
              parentId = rs.getInt(10);

              if(seriesType == NewAgentSeriesType.SERIES || seriesType == NewAgentSeriesType.SEASON) {
                tvHierarchicalContext.put(id, this);
              }
          }

          @Override
          public int hashCode() {
              return Objects.hashCode(imdbId);
          }

          @Override
          public boolean equals(Object obj) {
              if (this == obj)
                  return true;
              if (obj == null)
                  return false;
              if (getClass() != obj.getClass())
                  return false;
              ImdbMetadataResult other = (ImdbMetadataResult) obj;
              return Objects.equals(id, other.id);
          }

        @Override
        public String toString() {
            return "ImdbMetadataResult [imdbId=" + imdbId + ", extractedId=" + extractedId + ", title=" + title
                    + ", hash=" + hash + ", id=" + id + ", libraryId=" + libraryId + ", index=" + index + ", extraData="
                    + extraData + ", guid=" + guid + ", rating=" + rating + ", audienceRating=" + audienceRating
                    + ", resolved=" + resolved + ", type=" + type + ", seriesType=" + seriesType
                    + ", imdbRatingTaggingId=" + imdbRatingTaggingId + ", imdbRatingTagValue=" + imdbRatingTagValue + ", otherRatingTags=" + otherRatingTags + "]";
        }
      }

    @SuppressFBWarnings("ST_WRITE_TO_STATIC_FROM_INSTANCE_METHOD")
    public ImdbDatabaseSupport(SqliteDatabaseProvider provider, KeyValueStore newAgentMapping, ImdbPipelineConfiguration config) {
        this.provider = provider;
        this.newAgentMapping = newAgentMapping;
        this.config = config;

        if(config.executeUpdatesOverPlexSqliteBinary()) {
            testPlexSqliteBinaryVersion();
        }

        isNewExtraData = checkExtraDataFormat();
        Logger.info("NewExtraDataFormat has been identified as: {}", isNewExtraData);
        Globals.IS_NEW_EXTRA_DATA = isNewExtraData;
    }

    private boolean checkExtraDataFormat() {
        String QUERY = "SELECT COUNT(version) FROM schema_migrations WHERE version = 202309200901;";
        try(var handle = provider.queryFor(QUERY)) {
            return handle.result().getInt(1) == 1;
        } catch (SQLException e) {
            throw Utility.rethrow(e);
        }
    }

    @SuppressFBWarnings("DM_EXIT")
    private void testPlexSqliteBinaryVersion() {
        Path p = Paths.get(config.executeUpdatesOverPlexSqliteVersion);
        if(Files.notExists(p) || Files.isDirectory(p)) {
            Logger.error("Plex Sqlite3 binary has not been supplied under: {}", config.executeUpdatesOverPlexSqliteVersion);
            Logger.error("Either supply a correct path or run the application without the environment variable 'USE_PLEX_SQLITE_BINARY_FOR_WRITE_ACCESS'.");
            Logger.error("Application is shutting down NOW due to invalid configuration...");
            System.exit(-1);
        }

        try {
            var proc = new ProcessBuilder(config.executeUpdatesOverPlexSqliteVersion.trim()).redirectErrorStream(true).start();
            OutputStreamWriter br = new OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8);
            br.write("select sqlite_version(); PRAGMA compile_options;");
            br.close();

            StringBuffer sb = new StringBuffer();
            var reader = Main.EXECUTOR.submit(() -> {
                String line;
                InputStreamReader isr = new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8);
                try(BufferedReader rdr = new BufferedReader(isr)) {
                    while ((line = rdr.readLine()) != null) {
                        sb.append(line).append(" | ");
                    }
                } catch (IOException e) {
                    e.printStackTrace();
                }
            });


            var result = proc.waitFor(10, TimeUnit.SECONDS);
            if(result) {
                // The output is read on another thread: wait until it has all of it before checking it.
                reader.get(10, TimeUnit.SECONDS);
            }
            if(!result) {
                Logger.error("Checking Plex SQLite version took more than 10s... Likely invalid binary supplied @ {}. Exiting tool...", config.executeUpdatesOverPlexSqliteVersion);
                Logger.error("====== Dumping STD::OUT ======");
                Logger.error(sb.toString());
                Logger.error("============");
                System.exit(-1);
            } else {
                if(!sb.toString().startsWith("3.")) {
                     Logger.error("INVALID PLEX SQLITE BINARY SUPPLIED @ {} -> RETURNED {} != 3.x | APPLICATION WILL SHUTDOWN", config.executeUpdatesOverPlexSqliteVersion, sb.toString());
                     System.exit(-1);
                } else {
                    if(!sb.toString().contains("ENABLE_ICU")) {
                        Logger.error("INVALID PLEX SQLITE BINARY SUPPLIED @ {} -> No match 'ENABLE_ICU' in loaded extensions. | APPLICATION WILL SHUTDOWN", config.executeUpdatesOverPlexSqliteVersion);
                        System.exit(-1);
                    }
                    Logger.info("Plex SQLite binary version: {}", sb.toString());
                }
            }
        } catch(Exception e) {
            throw Utility.rethrow(e);
        }
    }

    public RequestedImdbMetadata requestEntries(long libraryId, LibraryType type) {
        // media_item_count >= 1: items with multiple versions (e.g. a 1080p and a 4K file) have a count of 2+ and must be rated too
        return requestMetadata("SELECT id, library_section_id, guid, title, extra_data, hash, rating, audience_rating, \"index\", parent_id from metadata_items WHERE media_item_count >= 1 AND library_section_id = " + libraryId, libraryId, type);
    }

    public RequestedImdbMetadata requestTvSeriesRoot(long libraryId) {
        return requestMetadata("SELECT id, library_section_id, guid, title, extra_data, hash, rating, audience_rating, \"index\", parent_id from metadata_items WHERE media_item_count = 0 AND parent_id IS NULL AND library_section_id = " + libraryId, libraryId, LibraryType.SERIES);
    }

    public RequestedImdbMetadata requestTvSeasonRoot(long libraryId) {
        return requestMetadata("SELECT id, library_section_id, guid, title, extra_data, hash, rating, audience_rating, \"index\", parent_id from metadata_items WHERE media_item_count = 0 AND parent_id NOT NULL AND library_section_id = " + libraryId, libraryId, LibraryType.SERIES);
    }

    private RequestedImdbMetadata requestMetadata(String query, long libraryId, LibraryType type) {
        boolean persistMapping = false;

        try(var handle = provider.queryFor(query)){
            List<ImdbMetadataResult> list = new ArrayList<>();
            Map<Integer, ImdbMetadataResult> mapping = new HashMap<>();
            while(handle.result().next()) {
                var m = new ImdbMetadataResult(handle.result(), type, mapping);
                if(updateNewAgentMetadataMapping(m)) {
                    persistMapping = true;
                }
                list.add(m);
            }

            if(persistMapping) { newAgentMapping.dump(); }

            readRatingsList(list, libraryId);
            return new RequestedImdbMetadata(list, mapping);
        } catch (SQLException e) {
            throw Utility.rethrow(e);
        }
    }

    private void readRatingsList(List<ImdbMetadataResult> list, long libraryId) throws SQLException {
        Map<Integer, ImdbMetadataResult> byId = new HashMap<>();
        list.forEach(m -> byId.put(m.id, m));

        try(var handle = provider.queryFor("SELECT tg.id, tg.metadata_item_id, t.tag, tg.text FROM taggings tg JOIN tags t ON t.id = tg.tag_id JOIN metadata_items mi ON mi.id = tg.metadata_item_id"
                + " WHERE t.tag_type = " + PlexRatingsList.TAG_TYPE + " AND mi.library_section_id = " + libraryId + " ORDER BY tg.id")) {
            while(handle.result().next()) {
                var m = byId.get(handle.result().getInt(2));
                if(m == null)
                    continue;
                if(PlexRatingsList.IMDB.equalsIgnoreCase(handle.result().getString(3)) && m.imdbRatingTaggingId == null) {
                    m.imdbRatingTaggingId = handle.result().getInt(1);
                    m.imdbRatingTagValue = handle.result().getString(4);
                } else {
                    m.otherRatingTags = true;
                }
            }
        }
    }

    private boolean updateNewAgentMetadataMapping(ImdbMetadataResult m) throws SQLException {
        if(newAgentMapping == null)
            return false;

        if(!Globals.isNewAgent(m))
            return false;

        // Always re-read the external ids: Plex corrects them over time (e.g. a fixed IMDB id), and a
        // cached entry that already contains an IMDB id would otherwise never be refreshed.
        String v = newAgentMapping.lookup(m.guid);

        StringBuilder sb = new StringBuilder();
        try(var handle = provider.queryFor("SELECT t.tag FROM taggings tg LEFT JOIN tags t ON tg.tag_id = t.id AND t.tag_type = 314 WHERE tg.metadata_item_id = " + m.id + " AND t.tag NOT NULL ORDER BY t.tag ASC")) {
            while(handle.result().next()) {
                sb.append(handle.result().getString(1)).append("|");
            }
        }

        if(sb.length() > 0) { sb.deleteCharAt(sb.length()-1); }
        String result = sb.toString();
        boolean returnV = false;

        // Never replace an entry that has an IMDB id with one that has none. Several items can share a guid, and
        // a duplicate whose tags lack an IMDB id must not wipe it; this also keeps ids Plex has since dropped (as before).
        boolean wouldLoseImdb = v != null && v.contains("imdb://") && !result.contains("imdb://");
        if(!result.trim().isBlank() && !result.equals(v) && !wouldLoseImdb) {
            newAgentMapping.cache(m.guid, result);
            returnV = true;
            if(v == null) {
                Logger.info("Associated and cached {} with new movie/TV show agent guid {} ({}).", result, m.guid, m.title);
            } else {
                Logger.info("Updated cached external ids {} -> {} for new movie/TV show agent guid {} ({}).", v, result, m.guid, m.title);
            }
        }

        return returnV;
    }

    public void requestBatchUpdateOf(List<ImdbMetadataResult> items) throws SQLiteException {
        if(items.size() == 0)
            return;

        List<ImdbMetadataResult> newAgent = new ArrayList<>(),
                                 oldAgent = new ArrayList<>();

        items.forEach(i -> {
            if(Globals.isNewAgent(i)) {
                newAgent.add(i);
            } else {
                oldAgent.add(i);
            }
        });

        if(!newAgent.isEmpty()) {
            Logger.info("Running batch update for {} items with new plex agent.", newAgent.size());
            internalBatchUpdate(newAgent, true);
        }

        if(!oldAgent.isEmpty()) {
            Logger.info("Running batch update for {} item(s) with old plex agent.", oldAgent.size());
            internalBatchUpdate(oldAgent, false);
        }
    }

    private String sanitize(String s) {
        return s.replace("'", "\"");
    }

    @SuppressFBWarnings("DM_EXIT")
    private void internalBatchUpdateOverPlexSqliteBinary(List<ImdbMetadataResult> items, boolean isNewAgent, String plexSqliteBinaryPath) {

        Iterator<String> supplier = new Iterator<String>() {
            boolean last = false, begin = false;
            int idx = 0;

            @Override
            public String next() {
                if(!begin) {
                    begin = true;
                    return "BEGIN TRANSACTION;";
                }

                if(idx++ < items.size()) {
                    var item = items.get(idx-1);
                    Double d = isNewAgent ? item.audienceRating : item.rating;

                    //TODO: hotfix, investigate further only happened to one person over the entire tool lifetime
                    if(d == null) {
                        Logger.error("Null value encountered. Should not be possible. Skipping entry to not crash tool. Contact maintainer with this dump: " + Objects.toString(item));
                        return null;
                    }

                    return isNewAgent ? String.format(
                            "UPDATE metadata_items SET audience_rating = %s, extra_data = '%s', rating = NULL WHERE id = %s;%n", d, sanitize(item.extraData), item.id)
                            + PlexRatingsList.statements(item, d) : String.format(
                            "UPDATE metadata_items SET rating = %s, extra_data = '%s' WHERE id = %s;%n", d, sanitize(item.extraData), item.id);
                }
                last = true;
                return "COMMIT;\n.exit";
            }

            @Override
            public boolean hasNext() {
                return !last;
            }
        };

        StringBuilder outputErrors = new StringBuilder();

        try {
            var proc = new ProcessBuilder(config.executeUpdatesOverPlexSqliteVersion.trim(), config.dbLocation, "-batch").redirectErrorStream(true).start();

            var future = Main.EXECUTOR.submit(() -> {
                String line;
                InputStreamReader isr = new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8);

                try(BufferedReader rdr = new BufferedReader(isr)) {
                    while ((line = rdr.readLine()) != null) {
                        Logger.info(line);
                        outputErrors.append(line).append(" | ");
                    }
                } catch (IOException e) {
                    e.printStackTrace();
                }
            });

            OutputStreamWriter br = new OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8);

            Logger.info("Binary::EXECUTE_START");

            while(supplier.hasNext()) {
                var query = supplier.next();
                if(query == null)
                    continue;

                if(ImdbDockerImplementation.checkCapability(Capabilities.PRINT_SQLITE_BINARY_EXECUTE_STATEMENTS))
                    Logger.info("Binary::EXECUTE => {}", query.trim());

                br.write(query);
            }

            Logger.info("Binary::EXECUTE_END");
            br.close();

            future.get();

            var result = proc.waitFor(60, TimeUnit.SECONDS);
            if(!result) {
                Logger.error("Executing updates for {} item(s) took longer than 60s... Something bad happened... @ {}. Exiting tool...", config.executeUpdatesOverPlexSqliteVersion);
                Logger.error("Dumping SQlite 3 STD::OUT");
                Logger.error("===================");
                Logger.error(outputErrors.toString());
                Logger.error("===================");
                System.exit(-1);
            } else {
                var str = outputErrors.toString().trim();
                if(str.isBlank()) {
                    Logger.info("Update executed successfully via Plex SQLite binary call.");
                } else {
                    Logger.warn("Update via Plex SQLite binary call produced potential error messages. Please contact the author of the tool with this output:");
                    Logger.warn(str);
                    Logger.warn("==================================================");
                    System.exit(-1);
                }
            }
        } catch(Exception e) {
            throw Utility.rethrow(e);
        }
    }

    @SuppressFBWarnings({"DM_EXIT", "REC_CATCH_EXCEPTION", "DE_MIGHT_IGNORE"})
    private void internalBatchUpdate(List<ImdbMetadataResult> items, boolean isNewAgent) {

        if(config.executeUpdatesOverPlexSqliteBinary()) {
            internalBatchUpdateOverPlexSqliteBinary(items, isNewAgent, config.executeUpdatesOverPlexSqliteVersion);
            return;
        }

        boolean success = true;
        boolean mitigationIcuNeeded, mitigationIcuTriggersDisabled = false;
        List<AutoCloseable> close = new ArrayList<>();
        Map<String, String> disabledTriggers = new LinkedHashMap<>();

        try {

            // Mitigation
            var mitigationIcu = provider.connection.createStatement();
            close.add(mitigationIcu);
            var rs = mitigationIcu.executeQuery("SELECT name, sql FROM sqlite_master WHERE type = 'trigger' AND sql LIKE \"%ON metadata_items%\";");
            Map<String, String> storedSql = new HashMap<>();
            while(rs.next()) {
                storedSql.put(rs.getString(1), rs.getString(2));
            }
            rs.close();

            mitigationIcuNeeded = storedSql.size() > 0;
            Logger.info("PlexDB ICU Mitigation enabled: {}", mitigationIcuNeeded);

            if(mitigationIcuNeeded) {
                Logger.info("=== DATABASE CORRUPTION MITIGATION ===");
                Logger.info("Disabling the following metadata_items triggers temporarily:");

                for(var s : storedSql.entrySet()) {
                    Logger.info("{} => {}", s.getKey(), s.getValue());
                    var stmt = provider.connection.createStatement();
                    close.add(stmt);
                    stmt.executeUpdate(String.format("DROP TRIGGER %s;", s.getKey()));
                    disabledTriggers.put(s.getKey(), s.getValue());
                    Logger.info("Disabled Trigger: {}", s.getKey());
                }

                mitigationIcuTriggersDisabled = true;
                Logger.info("=== ALL metadata_items TRIGGERS DISABLED :: PROCEED UPDATE ===");
            }

            try(var s = provider.connection.prepareStatement(isNewAgent ? "UPDATE metadata_items SET audience_rating = ?, extra_data = ?, rating = NULL WHERE id = ?"
                    : "UPDATE metadata_items SET rating = ?, extra_data = ? WHERE id = ?")) {
                for(var item : items) {
                    Double d = isNewAgent ? item.audienceRating : item.rating;

                    //TODO: hotfix, investigate further only happened to one person over the entire tool lifetime
                    if(d == null) {
                        Logger.error("Null value encountered. Should not be possible. Skipping entry to not crash tool. Contact maintainer with this dump: " + Objects.toString(item));
                        continue;
                    }

                    s.setDouble(1, d);
                    s.setString(2, item.extraData);
                    s.setInt(3, item.id);
                    s.addBatch();
                }
                int[] records = s.executeBatch();
                for(int c : records) {
                    if (c == Statement.EXECUTE_FAILED) {
                        Logger.error("Batch Update failed: " + c + " | All: " + Arrays.toString(records));
                        success = false;
                        break;
                    }
                }

                if(success && isNewAgent) {
                    try(var ratingsList = provider.connection.createStatement()) {
                        for(var item : items) {
                            Double d = item.audienceRating;
                            if(d == null)
                                continue;
                            for(var sql : PlexRatingsList.statements(item, d).split("\\R")) {
                                if(!sql.isBlank())
                                    ratingsList.addBatch(sql);
                            }
                        }
                        ratingsList.executeBatch();
                    }
                }
            } catch (SQLException e) {
                success = false;
                throw Utility.rethrow(e);
            } finally {
                try {
                    if(success) {
                        provider.connection.commit();
                    } else {
                        provider.connection.rollback();
                    }
                } catch(SQLException e) {
                    throw Utility.rethrow(e);
                }
            }
        } catch(Exception e) {
            throw Utility.rethrow(e);
        } finally {
            for(AutoCloseable a : close) {
                try {
                    a.close();
                } catch (Exception e) {}
            }
            close.clear();

            if(mitigationIcuTriggersDisabled) {
                Map<String, String> uncompleted = new LinkedHashMap<>(disabledTriggers);
                try {
                    Logger.info("=== RESTORING metadata_items TRIGGERS AFTER UPDATE ===");
                    for(var s : disabledTriggers.entrySet()) {
                        var stmt = provider.connection.createStatement();
                        close.add(stmt);
                        stmt.executeUpdate(s.getValue());
                        Logger.info("Restored Trigger: {}", s.getKey());
                        uncompleted.remove(s.getKey());
                    }
                    Logger.info("=== DATABASE CORRUPTION MITIGATION COMPLETED :: TRIGGERS RESTORED ===");
                } catch (SQLException ex) {

                    if(uncompleted.isEmpty()) {
                        Logger.error(ex);
                        Logger.error("Unknown error encountered. Please contact the author of this tool.");
                        System.exit(-1);
                    }

                    Logger.error(ex);
                    Logger.error("======================================");
                    Logger.error("WARNING!!! COULD NOT RESTORE DISABLED TRIGGERS IN ICU MITIGATION!!!");
                    Logger.error("RUN THE TRIGGER CREATION QUERIES BELOW ON YOUR PLEX DATABASE MANUALLY TO RESTORE THE DISABLED TRIGGERS!");
                    Logger.error("======================================");
                    for(var s : uncompleted.entrySet()) {
                        Logger.error(s.getValue());
                    }
                    Logger.error("======================================");
                    Logger.error("TOOL WILL EXIT NOW! DON'T USE BEFORE HAVING EXECUTED THESE COMMANDS!");
                    Logger.error("CONTACT THE AUTHOR OF THIS TOOL IF YOU DON'T KNOW WHAT TO DO NOW!");
                    System.exit(-1);
                } finally {
                    for(AutoCloseable a : close) {
                        try {
                            a.close();
                        } catch (Exception e) {}
                    }
                }
            }
        }
    }

}
