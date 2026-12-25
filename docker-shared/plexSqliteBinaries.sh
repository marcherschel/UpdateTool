#!/bin/bash
# Extracts Plex's SQLite binary (and the libraries it needs) from the Plex Media Server .deb.
# Usage: plexSqliteBinaries.sh <plex version, see FLAVOUR>
set -euo pipefail

FLAVOR=$1
D_OS_ARCH=$(dpkg --print-architecture)
echo "ARCH :: $D_OS_ARCH"

case $D_OS_ARCH in
  amd64|i386|armhf|arm64)
  dl_url="https://downloads.plex.tv/plex-media-server-new/${FLAVOR}/debian/plexmediaserver_${FLAVOR}_${D_OS_ARCH}.deb"
  ;;
  *)
  echo "INVALID_ARCHITECTURE_FOR_PLEX_SQLITE_DL: ${D_OS_ARCH}"
  exit 1
  ;;
esac

wget -nv -O plex_tmp "$dl_url"
ar x plex_tmp
tar -xf data.tar.xz
rm -f plex_tmp debian-binary _gpgplex control.tar.* data.tar.xz
mv "usr/lib/plexmediaserver" "plexsqlitedriver"
rm -rf etc usr
cd plexsqlitedriver
# "Plex SQLite" starts "Plex Media Server" as its child process, so that binary stays.
rm -f CrashUploader 'Plex Media Fingerprinter' 'Plex Relay' 'Plex Transcoder' 'Plex Commercial Skipper' 'Plex Media Scanner' 'Plex Tuner Service' 'Plex DLNA Server' 'Plex Script Host'
rm -rf Resources etc lib/dri

OUTPUT=$(echo "select sqlite_version();" | "./Plex SQLite" || true)
if [[ "$OUTPUT" == "3"* ]]; then
    echo "PLEX_SQLITE_DEPLOYED @ ${PWD} (SQLite ${OUTPUT})"
elif [[ "$D_OS_ARCH" == "arm64" || "$D_OS_ARCH" == "armhf" ]]; then
    echo "PLEX_SQLITE_DEPLOYMENT_ERROR, bypassed on ${D_OS_ARCH}: ${OUTPUT}"
else
    echo "PLEX_SQLITE_DEPLOYMENT_ERROR: ${OUTPUT}"
    exit 1
fi
