# syntax=docker/dockerfile:1@sha256:572cebbc2b15e6f84c077742952674889cb63cd5e9b80abdffcbe587b6f19183
# Multi-arch image (linux/amd64, linux/arm64, linux/arm/v7). Build from the repository root:
#   docker buildx build -f updatetool-docker/Dockerfile --build-arg VERSION=X.Y.Z .
# The jar is built from source here, so the image's SBOM and provenance describe what it runs.

FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk@sha256:a3004be8af9de358fb952d3535a3c3475d16d32430b9dff29f91a6fb8f9c8677 AS build
ARG VERSION=
WORKDIR /src
COPY gradlew settings.gradle build.gradle VERSION ./
COPY gradle/ gradle/
COPY updatetool-gui/build.gradle updatetool-gui/VERSION updatetool-gui/
COPY src/ src/
RUN --mount=type=cache,target=/root/.gradle \
    sh ./gradlew --no-daemon -q :jar ${VERSION:+-Pversion=$VERSION} \
 && cp build/libs/UpdateTool-*.jar /tool.jar \
 && cp build/generated/resources/version/VERSION /VERSION

# Plex's own SQLite build (with ICU), used for all writes to the Plex database.
FROM debian:trixie-slim@sha256:faa19aad47c2bab02ff384beff2e98af8a452d6a089015a639b502e123d48979 AS plex
RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates wget binutils xz-utils \
 && rm -rf /var/lib/apt/lists/*
WORKDIR /usr/app
COPY FLAVOUR docker-shared/plexSqliteBinaries.sh ./
RUN ./plexSqliteBinaries.sh "$(cat FLAVOUR)"

# The Java 25 runtime per target architecture (TARGETARCH); only the one being built is pulled.
FROM eclipse-temurin:25-jre@sha256:daac5882d913911e9e6a8636545b89fa774963a97a2f18f57825d288246ff15a AS runtime-amd64
FROM eclipse-temurin:25-jre@sha256:daac5882d913911e9e6a8636545b89fa774963a97a2f18f57825d288246ff15a AS runtime-arm64
# linux/arm/v7: Temurin has no 32-bit ARM build of Java 21+, and Debian's openjdk-25 on armhf is
# Hotspot Zero (interpreter only). BellSoft's Liberica JRE 25 for armhf has the JIT. Its armhf
# package still depends on the pre-time_t-transition library names (libasound2, ...), which only
# bookworm has.
FROM debian:bookworm-slim@sha256:8fc23199a66929a35c183c2592c022cd5a99f07fd512fc0e1b9cee4b7329fe2c AS runtime-arm
COPY docker-shared/bellsoft-archive-key.asc /etc/apt/keyrings/bellsoft.asc
RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates \
 && echo "deb [signed-by=/etc/apt/keyrings/bellsoft.asc] https://apt.bell-sw.com/ stable main" > /etc/apt/sources.list.d/bellsoft.list \
 && apt-get update \
 && apt-get install -y --no-install-recommends bellsoft-java25-runtime \
 && rm -rf /var/lib/apt/lists/* \
 && ln -s "$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")" /opt/java
ENV JAVA_HOME=/opt/java

FROM runtime-${TARGETARCH}
ARG VERSION=dev
ARG REVISION=unknown
LABEL org.opencontainers.image.title="UpdateTool" \
      org.opencontainers.image.description="Updates IMDB ratings in Plex Media Server libraries" \
      org.opencontainers.image.source="https://github.com/marcherschel/UpdateTool" \
      org.opencontainers.image.licenses="GPL-3.0-only" \
      org.opencontainers.image.version="${VERSION}" \
      org.opencontainers.image.revision="${REVISION}"
# wget: version hint in bootstrap.sh, tree: DOCKER_DEBUG_PRINT_TREE_OF_PLEX_PATHS
RUN apt-get update \
 && apt-get install -y --no-install-recommends wget tree \
 && rm -rf /var/lib/apt/lists/*
WORKDIR /usr/app
COPY --from=plex /usr/app/plexsqlitedriver /usr/app/plexsqlitedriver
COPY --from=build /tool.jar /VERSION /usr/app/
COPY docker-shared/bootstrap.sh docker-shared/entry.sh /usr/app/
VOLUME /config
WORKDIR /config
ENTRYPOINT ["/usr/app/entry.sh"]
