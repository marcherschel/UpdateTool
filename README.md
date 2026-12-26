# Rating update tool for IMDB ratings in Plex libraries

A tool to update the IMDB ratings for Plex libraries that contain movies via the IMDB, TMDB and TVDB agents.

For any questions regarding configuration just point an agent at this repository + your question. They'll usually figure it out! 🤞 

[![CI](https://github.com/marcherschel/UpdateTool/actions/workflows/ci.yaml/badge.svg?branch=main)](https://github.com/marcherschel/UpdateTool/actions/workflows/ci.yaml?query=branch%3Amain)
[![UpdateTool release](https://img.shields.io/github/v/release/marcherschel/UpdateTool?filter=!g*&label=UpdateTool)](https://github.com/marcherschel/UpdateTool/releases/latest)
[![GUI release](https://img.shields.io/badge/dynamic/yaml?url=https%3A%2F%2Fraw.githubusercontent.com%2Fmarcherschel%2FUpdateTool%2Fmain%2Fupdatetool-gui%2FVERSION&query=%24&label=GUI&prefix=v&color=blue)](https://github.com/marcherschel/UpdateTool/releases?q=GUI)
[![GitHub downloads](https://img.shields.io/github/downloads/marcherschel/UpdateTool/total)](https://github.com/marcherschel/UpdateTool/releases)
[![Java 25+](https://img.shields.io/badge/Java-25%2B-orange)](https://adoptium.net/temurin/releases/?version=25)
[![Docker Pulls](https://img.shields.io/docker/pulls/mynttt/updatetool)](https://hub.docker.com/r/mynttt/updatetool)
[![Docker Image Size (tag)](https://img.shields.io/docker/image-size/mynttt/updatetool/latest)](https://hub.docker.com/r/mynttt/updatetool/tags)
[![License](https://img.shields.io/github/license/marcherschel/UpdateTool)](https://github.com/marcherschel/UpdateTool/blob/main/LICENSE)
[![GitHub issues](https://img.shields.io/github/issues/marcherschel/UpdateTool)](https://github.com/marcherschel/UpdateTool/issues)
[![GitHub top language](https://img.shields.io/github/languages/top/marcherschel/UpdateTool)](https://github.com/marcherschel/UpdateTool)
<span class="badge-paypal"><a href="https://paypal.me/mynttt" title="Donate to this project using Paypal"><img src="https://img.shields.io/badge/paypal-donate-yellow.svg" alt="PayPal donate button" /></a></span>

## Important

> [!CAUTION]
> **UpdateTool writes directly into Plex's SQLite database while Plex is running.** That is only safe if both programs open the database file **the same way**, so they can see each other's file locks. If they can't, both write at once and the database gets corrupted (`database disk image is malformed`).
>
> **Safe:**
> - UpdateTool and Plex run on the same machine (both natively, or both in Docker on the same Linux host).
> - Both reach the database through **the exact same path**.
>
> **Not safe** (unless you stop Plex while UpdateTool runs):
> - **Plex installed directly on macOS or Windows, with UpdateTool in Docker** (Docker Desktop, OrbStack, Colima, …). Docker runs in a virtual machine there, which can't see Plex's file locks. Run the UpdateTool jar or GUI directly on the computer instead.
> - **Unraid with mixed paths**, e.g. Plex using `/mnt/cache/appdata/...` and UpdateTool using `/mnt/user/appdata/...` (or the other way round). Give both containers the same path.
> - The Plex database on a **network share** (NFS, SMB).
>
> **Take a backup of your Plex database before you first try this tool!**
>
> Functionality may break if the Plex database schema changes or if IMDb stops providing a public rating dataset. In such cases, the tool will safely stop execution without affecting your database.  
>
> The author assumes no responsibility for any potential damage to your Plex Media Server database.
>
> [Plex Official DB Repair Instructions](https://support.plex.tv/articles/repair-a-corrupted-database/) - [DBRepair Community Tool](https://github.com/ChuckPa/DBRepair)

> [!NOTE]
> If you receive rating updates for episodes but not for TV shows, you need a **TVDB API key**.
>
> This occurs because the tool retrieves IMDb IDs for episodes directly from the database, but for TV shows it only finds TVDB IDs. These must be resolved into IMDb IDs via the TVDB API, which requires a valid key.
>
> Without an API key, TV show ratings cannot be updated - you can [get a free TVDB API key through their points system](https://thetvdb.com/points).

> [!TIP]
> The **new Plex TV Show agent** is now the default for Plex libraries.  
>
> This tool supports the new agent. Shows and episodes without an IMDb id are resolved through **TVDB v4** or **TMDB** (`TMDB_API_KEY`). Plex dropped TheTVDB on 2026-12-03, so new shows and episodes only carry TMDB ids: set `TMDB_API_KEY` to rate them.  
> An episode is only resolved through TMDB if Plex and TMDB number it the same way (checked against the episode's TMDB id); episodes of shows in DVD or absolute order may stay unrated instead of getting another episode's rating.  
>
> To enable processing of libraries that use the new agent, you must explicitly opt in. Otherwise, those libraries will be skipped.  
>
> Read more about how to opt in [here](#opt-in-for-libraries-using-the-new-tv-show-agent).

-----

- to run this without docker on Linux in a headless mode check out [this issue](https://github.com/marcherschel/UpdateTool/issues/70)
- if you want to run this on Windows without docker look [here](https://github.com/marcherschel/UpdateTool/wiki/Installation-on-Windows) - there is also a GUI for the tool that is discussed [here](#GUI).

## What does this do?

The Plex IMDB agent is kind of meh... Sometimes it is not able to retrieve the ratings for newly released movies even tho it matches the IMDB ID with them. It is impossible to comfortable add the rating manually from the users perspective.

This tool allows you to update the database that stores this data with the correct IMDB ratings. It will correct outdated and missing ratings and also set a flag to display the IMDB badge next to the ratings. The source used to retrieve the ratings is the official IMDB dataset that is updated daily and free for non-commercial use. Its download and refreshment will be handled automatically by this tool.

An advantage is that it works outside Plex by manipulating the local Plex database. Thus, no metadata refresh operations have to be done within Plex. It is faster and will not lead into the unforeseen consequences that one sometimes experiences with a Plex metadata refresh (missing or changed posters if not using a custom poster).

Before (Not IMDB matched)            |  After Match
:-------------------------:|:-------------------------:
![](img/star.PNG)  |  ![](img/imdb.PNG)

*Above are two different movies, that why the genres changed*

### This tool processes the following libraries:

Type | Description | Agent
:-------------------------:|:-------------------------:|:-------------------------:
MOVIE | Plex Movie Agent with IMDB | com.plexapp.agents.imdb
MOVIE | TMDB Movie Agent (if TMDB API key set) | com.plexapp.agents.themoviedb
MOVIE | New Plex Movie Agent (if IMDB as ratings source set) | tv.plex.agents.movie
TV SHOW | New Plex TV Show Agent (currently only for items that have the IMDB ID embedded in the Plex database and have been opted-in via a special environment variable) | tv.plex.agents.series
TV SHOW | TMDB Series Agent (if TMDB API key set) | com.plexapp.agents.themoviedb
TV SHOW | TVDB Series Agent (if TVDB auth string set) |com.plexapp.agents.thetvdb

In my library with 1800 movies it transformed entries for 698 items and 1000+ entries for series. If it is left running, every few days when a new IMDB data set is pulled a few ratings will update as well.

# Docker

Docker is on [dockerhub](https://hub.docker.com/r/mynttt/updatetool) (`linux/amd64`, `linux/arm64`, `linux/arm/v7`). Every release image comes with an SBOM, build provenance and a cosign signature, see [Verifying a release](#verifying-a-release).

## Environment Variables Guide

Name | Description
:-------------------------:|:-------------------------:|
`RESTART_ON_CRASH`|Automatically restarts the tool within the docker in case a crash is encountered. This must be set to `true` to have any effect. Once a crash is encountered, the docker container will not stop anymore but instead wait 10 seconds before trying to launch the tool again.
`USE_PLEX_SQLITE_BINARY_FOR_WRITE_ACCESS`|Allows to use the non-standard Plex SQLite3 version that diverged so strongly from the vanilla flavour that write operations with vanilla SQLite3 can cause database corruptions! Set this to `true` in the docker when using a version >= 1.6.0! This is the only way to be safe from corruptions as Plex continues to diverge from compatibility with vanilla SQLite3! If you're not using a docker version make sure that this points to the `Plex Media Server/Plex SQLite` binary that is located in the main Plex folder next to the `Plex Media Server` executable.
`ALLOW_WRITES_WITHOUT_PLEX_SQLITE`|Set to `true` to run with `USE_PLEX_SQLITE_BINARY_FOR_WRITE_ACCESS` turned off. UpdateTool then writes to the Plex database through its **bundled JDBC driver** (sqlite-jdbc, vanilla SQLite) instead of **Plex's own SQLite binary**. Vanilla SQLite lacks Plex's custom extensions (ICU collations, its own full text search setup), so these writes can corrupt the Plex database. Without this variable, UpdateTool refuses to start without Plex's SQLite. Not recommended.
`OVERRIDE_DATABASE_LOCATION`|Overrides the path where UpdateTool looks for the Plex database. The database needs to be contained in this folder. Useful if a docker container uses a volume and a different path structure. ([more here](#override-the-database-location))
`TMDB_API_KEY`|Enables TMDB Movie/Series library processing and TMDB resolution for the new TV Show agent. Accepts either the API Key or the API Read Access Token from [your TMDB API settings](https://www.themoviedb.org/settings/api): both give access to the same data, use whichever you have
`TVDB_API_KEY`|Enables TVDB Series library processing using either the v3 legacy key or the v4 pin
`UNLOCK_FOR_NEW_TV_AGENT`|Opt-in for libraries using the new TV Show agent. All libraries that are opted-in this way will have their ratings changed to IMDB ratings by this tool ([more here](#opt-in-for-libraries-using-the-new-tv-show-agent))
`IGNORE_LIBS`|Ignore libraries with certain IDs ([more here](#Ignore-libraries-from-being-updated))
`MIN_VOTES`|Only use IMDB ratings with at least this many votes, globally or per library ([more here](#minimum-number-of-imdb-votes))
`CAPABILITIES`|Custom flags for the tool ([more here](#supply-custom-capability-flags))
`JVM_MAX_HEAP`|Only relevant for the docker. Specify max. heap allocatable by the JVM (default 256m). Can be useful if you have a really large library (40000+ items) and you run in memory related crashes. Must be specified in bytes (i.e. 256m, 1g, 2g, 512m)

Deprecated variables can still be used although their usage is discouraged.

### Deprecated Environment Variables
Name | Description | Deprecation
:-------------------------:|:-------------------------:|:-------------------------:|
`TVDB_AUTH_STRING`|Enables TVDB Series library processing|API Key is enough for this tool to work

## Running the docker image

```bash
docker pull mynttt/updatetool

# Without TMDB fallback

docker run -dit -e RUN_EVERY_N_HOURS=12 \
    -v "/mnt/data/Plex Media Server":/plexdata \
    -v "/mnt/data/imdpupdaterconfig":/config \
    mynttt/updatetool

# With TMDB fallback

docker run -dit -e RUN_EVERY_N_HOURS=12 \
    -e TMDB_API_KEY=yourkey \
    -v "/mnt/data/Plex Media Server":/plexdata \
    -v "/mnt/data/imdpupdaterconfig":/config \
    mynttt/updatetool
    
# With TMDB fallback and TVDB resolvement for series

docker run -dit -e RUN_EVERY_N_HOURS=12 \
    -e TMDB_API_KEY=yourkey \
    -e TVDB_API_KEY=tvdbapikey \
    -v "/mnt/data/Plex Media Server":/plexdata \
    -v "/mnt/data/imdpupdaterconfig":/config \
    mynttt/updatetool
```

Explained:

```bash
docker run -dit 
     # Invoke every 12h
    -e RUN_EVERY_N_HOURS=12 \
     # Optional parameter: will try to get an IMDB ID from TMDB matched items
    -e TMDB_API_KEY=yourkey \
    -e TVDB_API_KEY=tvdbapikey \
     # The plex data root (that contains Plug-ins, Metadata, ...
     # https://support.plex.tv/articles/202915258-where-is-the-plex-media-server-data-directory-located/
    -v "/mnt/data/Plex Media Server":/plexdata \
     # A path where you want to store the log and state files
    -v "/mnt/data/imdpupdaterconfig":/config \
    mynttt/updatetool
```

[Where is the data folder of the Plex Media Server located on my system?](https://support.plex.tv/articles/202915258-where-is-the-plex-media-server-data-directory-located/)

[TVDB API Key](https://thetvdb.com/dashboard/account/apikey)

*"/mnt/data/Plex Media Server" and "/mnt/data/imdpupdaterconfig" are just sample paths! Set your own paths there or it will probably not work!*

*On windows the \ syntax to make the command multiline will not work. You have to remove those and make the command a single line command!*

## Other configuration values

### Opt-in for libraries using the new TV Show agent

Because the new agent only allows to choose between TVDB/TMDB ratings via the Plex UI libraries that shall be touched by UpdateTool have to be explicitly opted-in. This is a safety feature to not accidentally wreck libraries of users who wish to not have UpdateTool change their new TV Show agent libraries to IMDB ratings. Until you can set IMDB via the UI this will be the to-go way of having UpdateTool process these libraries.

`UNLOCK_FOR_NEW_TV_AGENT` takes a list of library ids as a semicolon seperated string. You can find the id of a plex library by starting the tool and looking at the beginning of the log. It reports the name, type and ID of all detected libraries.

```
[INFO ] - 2022-01-18 15:21:47 @ ImdbDockerImplementation$ImdbBatchJob.lambda$run$0: Found library [MOVIE] Movies (ID=1) with agent: com.plexapp.agents.imdb and 1831 item(s).
[INFO ] - 2022-01-18 15:21:47 @ ImdbDockerImplementation$ImdbBatchJob.lambda$run$0: Found library [SERIES] TV Shows (ID=7) with agent: com.plexapp.agents.thetvdb and 2382 item(s).
```

**Examples:**

Opting-in only the new TV Show agent library with ID 1: 

```
UNLOCK_FOR_NEW_TV_AGENT="1"
```

Opting-in the new TV Show agent libraries with the IDs 1, 5, 8: 

```
UNLOCK_FOR_NEW_TV_AGENT="1;5;8"
```

### Ignore libraries from being updated

You can ignore libraries by setting the environment variable `IGNORE_LIBS`.

`IGNORE_LIBS` takes a list of library ids as a semicolon seperated string. You can find the id of a plex library by opening it in plex and then looking at the URL in the browser.

The way of finding the matching IDs is by looking at the log when the tool starts - it will report the name, type and ID of the detected libraries:

```
[INFO ] - 2022-01-18 15:21:47 @ ImdbDockerImplementation$ImdbBatchJob.lambda$run$0: Found library [MOVIE] Movies (ID=1) with agent: com.plexapp.agents.imdb and 1831 item(s).
[INFO ] - 2022-01-18 15:21:47 @ ImdbDockerImplementation$ImdbBatchJob.lambda$run$0: Found library [SERIES] TV Shows (ID=7) with agent: com.plexapp.agents.thetvdb and 2382 item(s).
```

**Examples:**

Ignoring only the library with ID 1: 

```
IGNORE_LIBS="1"
```

Ignoring the libraries with the IDs 1, 5, 8: 

```
IGNORE_LIBS="1;5;8"
```

### Minimum number of IMDB votes

A title with a handful of votes can have a 9.8 on IMDB, which makes sorting by rating useless. With `MIN_VOTES` UpdateTool only uses IMDB ratings that have at least that many votes. Items below the minimum are left as they are: they keep whatever rating they have.

`MIN_VOTES` takes `;` separated entries: a plain number is the minimum for all libraries, `<library id>:<votes>` sets it for one library. Library ids are the ones UpdateTool prints at the beginning of its log.

```sh
# At least 1000 votes everywhere
MIN_VOTES="1000"
# At least 1000 votes, but only 100 in library 3 and no minimum in library 6
MIN_VOTES="1000;3:100;6:0"
# Only library 3 needs 100 votes, all other libraries have no minimum
MIN_VOTES="3:100"
```

Ratings UpdateTool has to screen scrape from imdb.com (titles missing from IMDB's dataset) come without a vote count, so they are not used in libraries with a minimum.

### Supply custom capability flags

You can apply custom flags to the tool via the `CAPABILITIES` environment variable.

Currently the following flags exist:

Flag | Description
:-------------------------:|:-------------------------:|
`NO_TV` |Ignore all TV Show libraries
`NO_MOVIE` | Ignore all Movie libraries
`DONT_THROW_ON_ENCODING_ERROR` | Supress forced quits if decoding errors of extra data are encountered due to corrupt items in the library
`IGNORE_NO_MATCHING_RESOLVER_LOG`|Supresses printing items that have no matching resolver to the log
`IGNORE_SCRAPER_NO_RESULT_LOG`|Supresses printing web scraper no-match results that either have no rating on the IMDB website or are not allowed to be rated by anyone on the IMDB website and thus will never have ratings
`DISABLE_SCREEN_SCRAPE`|Disables the screen scraping unit (extracts IMDB ratings from the website if not in dataset) in case that there are issues with the IMDB web page such as 503 errors and timeouts that cause unsuccessful results and slow down the metadata lookup process immensely.
`PRINT_SQLITE_BINARY_EXECUTE_STATEMENTS`|Prints out the SQLite binary execute statements for diagnostic purposes
`ON_DEMAND`|Quit after running once, ignoring the (n) hour scheduling
`DONT_STRIP_OTHER_RATING_PROVIDERS`|Skips the step where rating labels provided by other providers such as TMDB/Rotten Tomatoes are removed
`IGNORE_TV_SHOW_EPISODES`|Don't update ratings for TV Show episodes
`DUMP_ENV_VARS_ON_STARTUP`|Dump environment variables on startup for debugging purposes
`IMDB_RATINGS_ONLY`|Plex Web 4.160+ shows a list of ratings (IMDB, Rotten Tomatoes, TMDB) per movie, show and episode of the new Plex agents. Removes everything but IMDB from that list, so only the IMDB rating is shown. Plex puts the other ratings back when it refreshes an item's metadata; the next run removes them again. Without this flag only the IMDB entry of the list is kept up to date

Multiple flags can be supplied as a semicolon separated string.

**Examples:**

Don't process TV libraries

```
CAPABILITIES="NO_TV"
```

Render the tool useless by skipping TV and Movie libraries

```
CAPABILITIES="NO_TV;NO_MOVIE"
```

### Override the database location

In some cases it might be required to override the location of the database file as the local folder structure is different from the standardized `Plex Media Folder/Plug-in Support/Databases/*.db` pattern.

The Plex database file (`com.plexapp.plugins.library.db`) has to be in the supplied folder in order for UpdateTool to recognize it.

```
OVERRIDE_DATABASE_LOCATION="/opt/myspecialpath/theplexdb"
```

# Technical details

### Technical Runtime requirements

- Java >= 25

This tool supplies one mode at the moment:

### imdb-docker
Provides a watchdog for scheduled IMDB update operations that once started will run every N hours over all IMDB supported libraries.
The tool is supplied with its parameters via environment variables.

It can then be invoked with:
- no args (every 12h)
- the schedule arg (every n hour(s))

```
java -jar UpdateTool-xxx.jar imdb-docker {}
java -jar UpdateTool-xxx.jar imdb-docker {schedule=12}
```

Example:

```bash
# Export variables if on Linux/Mac
PLEX_DATA_DIR="/mnt/user/Plex Media Server"
export PLEX_DATA_DIR

# Export variables if on Windows
set PLEX_DATA_DIR=C:\User\Data\Plex Media Server

# Default start
java -jar UpdateTool-xxx.jar imdb-docker {}
# Run every 5 hours
java -jar UpdateTool-xxx.jar imdb-docker {schedule=5}
```

### GUI

There is also a GUI to assist users that feel uncomfortable with the CLI way of interacting with the tool. It supports Windows, macOS and Linux (x64 and ARM) and can be downloaded from the [GUI releases](https://github.com/marcherschel/UpdateTool/releases?q=GUI) (tags `gX.Y.Z`):

- `UpdateTool-GUI-<platform>-X.Y.Z-standalone.zip|tar.gz` brings its own Java runtime: **no Java installation needed**. Unpack it and start `UpdateTool-GUI` (on macOS `UpdateTool-GUI.app`). The first start on macOS and Windows needs one extra step, see [Starting the unsigned standalone GUI](#starting-the-unsigned-standalone-gui).
- `UpdateTool-GUI-<platform>-X.Y.Z.jar` runs on an installed [Java 25+ runtime](https://adoptium.net/temurin/releases?version=25).

![](https://raw.githubusercontent.com/marcherschel/UpdateTool/main/img/gui.PNG)

The GUI automatically downloads and updates the used version of UpdateTool (checked against the release's `SHA256SUMS`) and runs it with the same Java runtime the GUI runs on, which it shows at the bottom. You are only required to set the path to the Plex Media Server data folder. If you want to enable TMDB/TVDB resolvement simply tick the boxes and supply the API keys via the text fields. To start and stop the tool use the respective buttons.

#### Starting the unsigned standalone GUI

The standalone apps are **not signed** with an Apple Developer ID or a Windows code signing certificate, and they won't be in the future. Both cost money every year and come with a verification process that doesn't fit a free hobby project. Instead, every release is built in the open by GitHub Actions and comes with build provenance and checksums, so you can check that a download is exactly what CI built (see [Verifying a release](#verifying-a-release)):

```sh
gh attestation verify UpdateTool-GUI-mac-aarch64-X.Y.Z-standalone.zip --repo marcherschel/UpdateTool
```

Because the apps are unsigned, macOS and Windows warn you the first time you start one. Once you allow it, it starts normally from then on.

**macOS** ("UpdateTool-GUI" can't be opened / Apple could not verify it is free of malware):

1. Unpack the zip and start `UpdateTool-GUI.app` once. macOS blocks it; close the dialog.
2. Open **System Settings -> Privacy & Security**, scroll down to the message about `UpdateTool-GUI` and click **Open Anyway**, then confirm with your password.

Or in Terminal, remove the quarantine flag macOS puts on downloaded files:

```sh
xattr -dr com.apple.quarantine /path/to/UpdateTool-GUI.app
```

On macOS 14 and older, right click the app -> **Open** -> **Open** works as well.

**Windows** ("Windows protected your PC", Microsoft Defender SmartScreen):

1. Unpack the zip and start `UpdateTool-GUI.exe`.
2. Click **More info**, then **Run anyway**.

If Windows blocks files inside the unpacked folder, right click the downloaded zip -> **Properties** -> tick **Unblock** -> **OK** before you unpack it.

**Linux** needs no extra step: unpack the tar.gz and start `UpdateTool-GUI/bin/UpdateTool-GUI`.

The plain `UpdateTool-GUI-<platform>-X.Y.Z.jar` files are not affected by this, but need an installed Java 25+.

# Releases

Releases are cut by the GitHub Actions workflows, never by hand:

- **UpdateTool** (jar + docker image): Actions -> `release-tool` -> Run workflow on `main` with `patch`, `minor` or `major`. The CI suite (build, unit tests, e2e) runs first; only then are the tag `X.Y.Z`, the docker image and the GitHub release created. `VERSION` on `main` - the update channel of running GUIs and containers - moves last, through a pull request that CI checks and auto-merges.
- **GUI**: Actions -> `release-gui` -> Run workflow on `main`. Builds the jars and the standalone apps for all five platforms, starts each of them once, then tags `gX.Y.Z`, releases and moves `updatetool-gui/VERSION` last (again through an auto-merged pull request).

`main` is protected by a ruleset: the `ci ok` check must pass for every change. The default branch was renamed from `master`; GUIs and containers released before that still poll `master/VERSION`, which GitHub redirects to `main` only as long as no branch named `master` exists again, so never create one. Renovate and the channel pull requests use short-lived [octo-sts](https://github.com/octo-sts/app) tokens (`.github/chainguard/*.sts.yaml`), so the octo-sts GitHub App must be installed on the repository. Pushing to Docker Hub needs the repository variable `DOCKERHUB_USERNAME` and the secret `DOCKERHUB_TOKEN` (optional variable `DOCKER_IMAGE`, default `mynttt/updatetool`).

## Verifying a release

```sh
# Jar: build provenance and SBOM attestations
gh attestation verify UpdateTool-X.Y.Z.jar --repo marcherschel/UpdateTool
gh attestation verify UpdateTool-X.Y.Z.jar --repo marcherschel/UpdateTool --predicate-type https://spdx.dev/Document/v2.3
# Checksums: keyless cosign signature from the release workflow
cosign verify-blob --bundle SHA256SUMS.sigstore.json \
  --certificate-identity-regexp '^https://github\.com/marcherschel/UpdateTool/\.github/workflows/release-(tool|gui)\.yaml@refs/heads/(main|master)$' \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com SHA256SUMS
sha256sum -c SHA256SUMS --ignore-missing
# Docker image: signature, provenance, SBOM
cosign verify mynttt/updatetool:X.Y.Z \
  --certificate-identity-regexp '^https://github\.com/marcherschel/UpdateTool/\.github/workflows/release-tool\.yaml@refs/heads/(main|master)$' \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com
gh attestation verify oci://docker.io/mynttt/updatetool:X.Y.Z --repo marcherschel/UpdateTool
docker buildx imagetools inspect mynttt/updatetool:X.Y.Z --format '{{ json .SBOM }}'
```

# Development

`./gradlew build` builds UpdateTool and the GUI (Java 25). The e2e suite (`e2e/`, run by CI for every pull request) runs the docker image against Plex databases built from `e2e/fixtures/*.sql` - small anonymized samples of real libraries covering every agent and schema UpdateTool handles - with TMDB and TVDB mocked through Docker DNS aliases and the real IMDb:

```sh
docker buildx build -f updatetool-docker/Dockerfile --load -t updatetool:e2e .
e2e/run.sh --list
e2e/run.sh all
```
