## 3.2.1
- automated dependency updates only, no functional changes:
  - Update plexinc/pms-docker Docker tag to v1.43.6.11212-fa660d0cd (#181)

## 3.2.0
- fixed episodes of the legacy TheTVDB agent resolved through the TVDB v4 API sometimes getting no IMDB rating: once a season's episodes were looked up, the other episodes of that season took the TVDB episode id for an IMDB id
- new Plex TV Show agent: shows and episodes that only have a TMDB id (everything Plex matched since it dropped TheTVDB on 2026-12-03) are now resolved through TMDB when `TMDB_API_KEY` is set [[141](https://github.com/marcherschel/UpdateTool/issues/141)]
  - episodes are looked up by their show and Plex's season/episode numbers, and only accepted if TMDB answers with the same episode, so shows Plex numbers differently (DVD or absolute order) are skipped instead of getting another episode's rating
  - episodes TMDB has no IMDB id for yet are tried again within 3 days
- `TMDB_API_KEY` accepts the TMDB API Read Access Token as well as the API Key (both give access to the same data)
- TMDB rate limiting (HTTP 429) is waited out and retried; a rate limited movie was marked as having no IMDB id for 30 days before
- docker: new `linux/arm/v7` (32-bit ARM) image; it runs BellSoft Liberica JRE 25, as Temurin has no 32-bit ARM build of Java 25
- docker: the `linux/arm64` image is held to the same rule as `linux/amd64`: Plex's own SQLite must run in it or the image is not built, and turning it off needs `ALLOW_WRITES_WITHOUT_PLEX_SQLITE=true` (arm64 used to bypass both)
- added `ALLOW_WRITES_WITHOUT_PLEX_SQLITE=true` to write through UpdateTool's bundled JDBC driver (vanilla SQLite) instead of Plex's own SQLite binary with its custom extensions, at the risk of corrupting the Plex database; it replaces the old bypass variable, which still works
- CI: the image is built and the e2e suite runs on `linux/arm64` and `linux/arm/v7` too; Renovate keeps the bundled Plex version (`FLAVOUR`) current
- releases: a weekly workflow cuts a patch release when only Renovate updates were merged since the last release; its changelog entry says so and lists them

## 3.1.0 (GUI 2.0.1)
- added `MIN_VOTES` to only use IMDB ratings with a minimum number of votes, for all libraries or per library [[118](https://github.com/marcherschel/UpdateTool/issues/118)]
- the IMDB entry of Plex's ratings list (shown by Plex Web 4.160+ next to Rotten Tomatoes and TMDB) now gets the same IMDB rating; it kept Plex's own, older value before
- added the `IMDB_RATINGS_ONLY` capability to remove the other entries (Rotten Tomatoes, TMDB) from that list, so Plex Web only shows the IMDB rating [[139](https://github.com/marcherschel/UpdateTool/issues/139)]
- fixed `USE_PLEX_SQLITE_BINARY_FOR_WRITE_ACCESS=false` permanently deleting Plex's `metadata_items` search triggers since 1.5.7: new items were missing from search and the full text index reported `database disk image is malformed`. The triggers are now dropped and restored in the same transaction as the update [[101](https://github.com/marcherschel/UpdateTool/issues/101)]
- README: which setups can corrupt the Plex database (Plex on macOS/Windows with UpdateTool in Docker, mixed Unraid paths, network shares) and why [[101](https://github.com/marcherschel/UpdateTool/issues/101)]
- GUI: survives GitHub hiccups: downloads retry with timeouts, a failed update check logs a one-line warning instead of a stack trace, and the GUI keeps using the UpdateTool it downloaded before if the check fails

## 3.0.0 (GUI 2.0.0)
- upgraded UpdateTool and the GUI to Java 25 LTS (Gradle 9, JavaFX 25); bare metal users need Java 25+
- API keys, TVDB PINs and tokens are never written to the logs anymore (also not through `DUMP_ENV_VARS_ON_STARTUP` or logged HTTP responses)
- fixed TV shows and episodes of libraries using the legacy TMDB agent only getting their rating on the second run
- fixed episodes and movies with a valid, rated IMDB id silently never getting an IMDB rating [[142](https://github.com/marcherschel/UpdateTool/pull/142)]
  - items with more than one version (e.g. a 1080p and a 4K file) were skipped entirely
  - items sharing an IMDB id (duplicates) overwrote each other, so only one of them was rated; this is the `Null value encountered. Should not be possible` error [[138](https://github.com/marcherschel/UpdateTool/issues/138)]
  - items with several IMDB ids (e.g. two-part episodes) now fall back to their other ids if the first one has no rating
  - IMDB ids that Plex corrects later are picked up instead of the cached old id
- GUI: standalone downloads for Windows, macOS (Intel + Apple silicon) and Linux (x64 + ARM) that bring their own Java runtime; the Java path setting is gone, the GUI runs UpdateTool with the runtime it runs on and shows it
- GUI: downloaded UpdateTool jars are checked against the release's `SHA256SUMS`; fixed an empty capability being passed when none was set and the GUI version comparison
- the docker image builds UpdateTool from source, runs on `eclipse-temurin:25-jre` and is published for `linux/amd64` and `linux/arm64` with SBOM, provenance attestation and cosign signature
- releases (jar, docker image, GUI) are built, tested end-to-end, attested and published by GitHub Actions
- removed the unraid installer (it shipped Java 17 and could no longer run UpdateTool) - run the docker image on unraid instead
- the docker image no longer ships Java 21.0.6, which is affected by CVE-2026-114938 ("Java4Shell") [[140](https://github.com/marcherschel/UpdateTool/issues/140)]

**Shoutouts 🎉**

Thanks a lot to [@rebelancap](https://github.com/rebelancap) for tracking down four separate causes of missing episode and movie ratings and fixing them in [#142](https://github.com/marcherschel/UpdateTool/pull/142) - tested against a real library of ~26,700 episodes, it closes a gap of 1,685 episodes without IMDB ratings and fixes the long-standing [#138](https://github.com/marcherschel/UpdateTool/issues/138)!

Thanks as well to [@paour](https://github.com/paour) for the detailed report of the Java vulnerability in the docker image, including a workaround for everyone until this release [[140](https://github.com/marcherschel/UpdateTool/issues/140)].

## 2.0.0
- upgraded build system & codebase to Java 21 LTS in order to realize long term support of this tool
  - Java 11 LTS is no longer supported - 21 will be supported for the next 2 1/2 years and upgrading to 25 LTS will be really simple now
  - because of this changing the runtime requirements for bare metal users I'm bumping a major release here
- fixed OutOfMemory issues regarding IMDB data sets for users with low memory systems (i.e. <= 256Mi) [[135](https://github.com/marcherschel/UpdateTool/issues/135)]
- added capabilities `IGNORE_TV_SHOW_EPISODES` and `DUMP_ENV_VARS_ON_STARTUP` for configuration
- added better output for unknown items; instead of only name + guid it now outputs the item id + library id so you can investigate the item in the database yourself

For GUI users nothing should change besides that you will need to upgrade to Java 21+ in order to run the tool (running the binary with Java 11 will fail as that version is too old).
- The existing GUI jar works on Java21+ without problems (verified on Windows).

**Shoutouts 🎉**

Thanks a lot to [@ShrinkWrapper](https://github.com/marcherschel/UpdateTool/issues/135#issuecomment-3385609463) for investigating the out of memory issues some users faced - without their help this fix would not have been possible that quickly!

## 1.9.2
- Log message improvement for items with no external Id's associated that makes fixing the match easier by giving the full context: `No external id associated with guid plex://episode/5d9c14e2e98e47001eba13c9 (..EPISODE_NAME.. <- ..SEASON_NAME.. <- ..SHOW_NAME..). Unable to process...`
- Library processing messages now give more context for people who want to monitor the logs i.e. `[INFO ] - 2024-11-01 14:04:13 @ ImdbPipeline.transformMetadata: Transformed entries for 0 items(s) (Library=TV Shows).`

## 1.9.1
- Changed code in `ImdbLibraryMetadata` that prevented resolving metadata for users with TV Shows when no TVDB API Key was present.
- The recommended way to use this tool is still in combination with a TVDB & TMDB API Key.

## 1.9.0
- Dump of ENV @ bootstrap to diagnose issues with wrongly configured systems in the future
- Deprecate running SQLite writes without having the Plex SQLite Binary configured to prevent corruptions (if you use the docker this has no impact)
- If you really want to run via JDBC you can set the environment variable `HACK_TO_BYPASS_THIS_ON_ARM_BUILDS` to any value to bypass this check.

## 1.8.2
- `DONT_STRIP_OTHER_RATING_PROVIDERS` capability flag supplied to prevent the removal of other rating provider labels.
This skips the background step behind `(Remove) Stripping useless badge data (RT, TMDB, TVDB) for: <ITEM>`

## 1.8.1
- `ON_DEMAND` capability flag supplied to bypass hourly scheduling for on-demand runs
This update is not interesting for docker/gui/script users interested in scheduled execution.

## 1.8.0
- Support for Plex v1.40.0.7775+ key:value format in extra data
- Older version of extra data for versions < v1.40.0.7775 is still supported
- The type is automatically determined based on the raw data, no user interaction needed

## 1.7.1
- reinistated TVDB v3 API as it is still functional

## 1.7.0
- Removed transactions from native SQLite binary interaction + using batch mode on binary to hopefully mitigate further SQLite corruption issues
- Added `PRINT_SQLITE_BINARY_EXECUTE_STATEMENTS` capability to further diagnose future potential SQLite statement/corruption issues
- Deprecated all code of now defunct TVDB v3 API
- Optimization of TVDB Show lookup efficiency
- Removed deprecated und useless XML file update feature
- Due to UnRaid/Docker inter-communication suspected database corruptions an installer to run UpdateTool bare metal on UnRaid has been created (Readme will be updated @ 15.02.2023 18:00 CET)

## 1.6.6
- Fixed broken ImdbScraper due to changes on IMDBs website.
- Updated the IMDB resolvement process to now factor in both TVDB/TMDB instead of just choosing one of them. This is in preparation to hopefully soon support IMDB lookup for items that only have a TMDB ID from the new Plex agent.

## 1.6.5
- Updated ImdbScraper to handle new IMDB web design. The scraper will now work again instead of throwing tons of `appears to not be allowed to be rated by anyone` messages.
- Mitigation added to automatically reset the set of scraper blacklisted items for older versions once on start-up, so you don't need to wait for 30 days until the scraper picks up those possibly wrongly blacklisted items again for processing.
- Changed internal expiration values for Scraper: `Refresh ratings => 7 days`, `Blacklist if unrated => 30 days` and `Blacklist if forbidden to be rated => 90 days` 

## 1.6.4
- New capabilities flag `DISABLE_SCREEN_SCRAPE` that allows to disable screen scraping if it causes problems (mainly timeouts and 503 requests which cause an unsuccessful and extremely slow metadata resolvement).
- Metadata resolvement will now give absolute and relative processed count updates via the log in case a lookup session takes longer than one minute. This is so large libraries do not give the impression of the tool having a hang-up. Example: `Current meta data resolvement status: [27399/46386] (59,07 %) - Next update in 1 minute.`
- More memory performant query building for native SQL binary usage via lazy loading iterator.
- Fixed bug where a malformed SQL query causes the tool to halt indefinitely. The tool will now exit and output the malformed queries for further diagnoses.
- Quick saves for metadata json files so progress will be saved after a crash/premature exit by user.

## 1.6.3b
- fixed "database not found" bug that some docker users experienced and could only solve it via a `OVERRIDE_DATABASE_LOCATION` entry

## 1.6.3
- Added capabilities `IGNORE_NO_MATCHING_RESOLVER_LOG` (Supresses printing items that have no matching resolver to the log) and `IGNORE_SCRAPER_NO_RESULT_LOG` (Supresses printing web scraper no-match results that either have no rating on the IMDB website or are not allowed to be rated by anyone on the IMDB website and thus will never have ratings).
- Bumped web scraper re-scanning to 14 days

## 1.6.2
- Bumped Plex SQLite native binary abortion timeout to avoid false alarms on weaker systems

## 1.6.1
- Added capability `DONT_THROW_ON_ENCODING_ERROR` that can be used to prevent forced shutdown if extra data of an item causes decoding errors.

## 1.6.0
- Bumped scraping blacklist expiry from 30 to 90 days
- Introduced `USE_PLEX_SQLITE_BINARY_FOR_WRITE_ACCESS` environment variable that allows to use Plex's own non-standard SQLite3 version for write operations. This should fix any kind of database corruptions that occurred mysteriously for some users. In non-docker environments, this must point to the Plex specific SQLite binary (contained in the Main Plex Folder next to the Plex Media Server binary). In docker environments this just needs to contain `true` in order to be used as the docker contains a local and stripped down version of Plex for this purpose.

## 1.5.8
- Added `OVERRIDE_DATABASE_LOCATION` environment variable in case that the `Plex Media Folder/Plug-in Support/Databases/*.db` folder structure is violated. (Folder needs to contain the database file tho! You can't change the name of that (yet)).

## 1.5.7
- Database corruption mitigation reworked in order to support newer plex versions
- Added some library processing details for easier debugging of potential future issues

## 1.5.6b
- bugfix regarding support for 16 char TVDB v3 keys

## 1.5.6
- support for 16 char TVDB v3 keys

## 1.5.5
- Added webscraper fuctionality with cache (7 days for existing items / 30 day ignore for not rated yet / permanent ignore for 404s) in case the IMDB rating set does not contain the rating for an entry to prevent `Ignoring: 'xyz' with IMDB ID: tt12345 supplies no valid rating := 'null'` situations

## 1.5.4
- Removed spammy messages in resolvement log
- Better handling for mitigation system
- Added mitigation for Plex ICU database change -> **USE ON YOUR OWN RISK UNTIL TESTED FIERCELY BY THE COMMUNITY!**
- Mitigation works by removing two database triggers before updating the ratings and adding them immediatly after again to bypass an SQLite crash due to no ICU extension included in the sqlite-jdbc build
- Bumped id error resolvement caching up to 30 days as most resolvement errors are 404s of dead shows anyways
- Fixed spammy "cached new movie agent xxx id message" that should not appear once an id has been cached

## 1.5.3
- One time mitigation added to combat cache name typo fix via cache reset

## 1.5.2
- TVDB v4 API is now supported. To use it just supply the PIN as the TVDB API key.
- To keep using v3 just use your legacy API key.

## 1.5.1
- TVDB fallback for movies in the new Plex Movie Agent
- Refactoring to support TVDB v4 in a future update

## 1.5.0
- First support for new TV Show Agent (right now only items that have the IMDB ID embedded within the Plex database will be changed -> support for TVDB/TMDB only resolvable items will come soon as for the TVDB resolvable items an update to the new v4 API has to be implemented first).
- This feature is opt-in which means you'll have to add the library IDs to the environment variable `UNLOCK_FOR_NEW_TV_AGENT`. Refer to more information to the main README.
- The opt-in occurs because with Plex it is only possible to switch between TVDB/TMDB but not IMDB. This is a security feature to not wreck the libraries of users that don't want IMDB ratings for their new agent TV Show libraries.
- Updated UpdateTool GUI to reflect changes.

## 1.4.7
- Updated SQLite3 dependency so ARM is supported on mac

## 1.4.6
- Fixed rare NPE

## 1.4.5
- Fixed crash on malformed XML

## 1.4.4
- Disabled XML error logging for non existing metadata XML files as these errors are not important. To re-enable these errors set the capability flag VERBOSE_XML_ERROR_LOG.

## 1.4.3b
- Hotfix for previously unfaced NPE. Added mitigation + logging to futher debug if it happens again with that user.

## 1.4.3
- IMDB id cleaning to minimize the amount of non matches after having an id resolved

## 1.4.2
- tmdb resolve bug fixed

## 1.4.1
- handle edge cases regarding imdb badges

## 1.4.0
- support for new plex movie agent (will only work on libraries that have the IMDB setting set and the external ids downloaded from plex metadata servers after refreshing the library again)

## 1.3.9b
- startup edge case on some systems fixed

## 1.3.9
- Internal changes to support multiple future implementations
- Added GC request call after a batch task completed so memory is freed after every invocation of a task
- Allow specifying JVM max. heap in case that giant libraries crash with the 256M default heap size
- JVM startup options modified so unused heap memory can be released

## 1.3.8
- Database corruption error should be finally fixed now!
- The rare error had something to do with inserting the current time into the changed_at field
- This would cause index index_metadata_items_on_changed_at to corrupt
- I could never reproduce this error, reddit user /u/techno_babble_ sent me logs from reindexing his database that allowed me to finally fix the error!

## 1.3.7
 - Deprecated environment variable TVDB_AUTH_STRING as TVDB API only requires the API Key
 - TVDB_AUTH_STRING can still be used, the API Key will be extracted automatically
 - New variable TVDB_API_KEY introduced which only takes the TVDB API Key

## 1.3.6
- Asynchronous resolvement => faster HTTP processing with APIs
- If TMDB capability exists (TMDB API key set) the tool will also go after movie libraries with the TMDB agent (com.plexapp.agents.themoviedb)
- Previously only libraries with the com.plexapp.agents.imdb were processed, although orphans with the TMDB agents were also resolved.
- This led to confusion and has now been changed to prevent users wondering why a library is being ignored
- Ability to ignore TV and Movie libraries by setting capabilities in the new CAPABILITIES environment variable
- Currently the following CAPABILITIES exist: NO_TV, NO_MOVIE. Both ignore the corresponding libraries.
- CAPABILITIES are configured as a semicolon separated list i.e: CAPABILITIES=NO_TV;NO_MOVIE would render this tool useless.
- This is to allow user configuration for future features.

## 1.3.5
  - TMDB matching for TV shows implemented, TV libraries that use the TMDB agent will now also get their ratings from IMDB as long as a TMDB API key is provided
  - Previously reported wrong rating issue has been fixed with this. The cause of these wrong ratings were older items with a TMDB agent set after the library has been converted to TVDB
  - Plex did not update the agent string for these items after the conversion
  - UpdateTool tried to resolve these items via TVDB as it thought they would all have the TVDB agent

## 1.3.4
  - TVDB API error handling improved by skipping invocation in case the API is unreachable

## 1.3.3
  - added option to ignore libraries via the environment variable IGNORE_LIBS.
  - libraries can be ignored by writing the library ids as a semicolon seperated string into the environment variable
  - Example: Ignoring only #1 -> IGNORE_LIBS=1 | Ignoring #1, #3 and #8 -> IGNORE_LIBS=1;3;8

## 1.3.2:
  - removed TMDB notnull assertion as API can return null in rare cases

## 1.3.1:
  - Database sections have been made critical
  - This means that the database is only open once in the beginning per tool iteration and shortly while doing an update (only if necessary)
  - This should only leave the database open for 1-2 seconds per iteration and hopefully eliminate all issues with plex!

## 1.3:
  - Series can now also be updated by utilizing TVDB to resolve IMDB ids
  - TVDB <=> IMDB resolvement only has to be done once
  - Items that fail to be resolved will be blacklisted for 14 days to prevent spamming TVDB on every iteration of the tool
  - TVDB authorization is a bit more complex than simply providing an API key, more about the topic is in the README.md

## 1.2.5:
  - Removed deprecated legacy CLI interface from project
  - Deprecated and removed OMDB interfaces and implementations, this tool will no longer use the OMDB API as IMDB provides a rating dataset that is refreshed daily and thus more up to date

## 1.2.4:
  - In case that the OMDB API fails for some users this tool will now dump some information that could help investigating the issue

## 1.2.3:
  - go back to sleep if the OMDb API fails for some reason instead of aborting execution
  - sleep interval between OMDb API calls that fail
  - better handling of SQLite concurrency by using a custom busy timer and closing all statements immediatly after using them to hopefully prevent BUSY_SNAPSHOT errors while Plex is working on the database.

## 1.2.2:
  - plex locking the database will not cause runtime termination, instead it will be waited until the lock goes away or execution will be canceled if that never happens to prevent endless waiting

## 1.2.1:
  - Tool now allows you to supply a TMDB API key that will try to update IMDB ratings if they are matched with the TMDB agent instead of the IMDB agent.
  - This will only update the rating but not change the agent. If you refresh metadata for that item the IMDB rating will probably be overriden.


## pre 1.2.1:
  - no data available
