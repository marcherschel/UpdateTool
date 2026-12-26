#!/usr/bin/env bash
# Runs one e2e scenario (see e2e/scenarios.json) against a built UpdateTool image.
#
#   e2e/run.sh <scenario> [image]      image defaults to updatetool:e2e
#   e2e/run.sh --list                  prints the scenario names
#
# A mock container answers as api.themoviedb.org, api.thetvdb.com and api4.thetvdb.com: network
# aliases on the scenario's Docker network, which Docker's embedded DNS resolves before any real
# DNS, so the real APIs are never reached and no real credentials are needed. Its TLS certificate
# is signed by a CA made for this run only, added to the JRE's default trust store. IMDb needs no
# key: the rating dataset and title pages come from the real IMDb.
# Needs docker, openssl and python3.
set -euo pipefail
cd "$(dirname "$0")"
e2e=$PWD

if [ "${1:-}" = --list ]; then
    python3 -I -c 'import json,sys; print("\n".join(k for k in json.load(open(sys.argv[1])) if not k.startswith("_")))' scenarios.json
    exit 0
fi

scenario=${1:?usage: e2e/run.sh <scenario> [image]}
image=${2:-updatetool:e2e}
# The image's own platform, passed to every run of it: on a host of another architecture (arm/v7
# under QEMU in CI) docker then runs it without a platform mismatch warning per container.
platform=$(docker image inspect -f '{{.Os}}/{{.Architecture}}{{with .Variant}}/{{.}}{{end}}' "$image")
# renovate: datasource=docker depName=python
mock_image=python:3-slim@sha256:0f67aa500f18586fe4e9bb124c4431661e28e5254fddab76027fc8b8fc751b8a

field() { python3 -I -c 'import json,sys; v=json.load(open(sys.argv[1]))[sys.argv[2]].get(sys.argv[3]); print(json.dumps(v) if isinstance(v,(dict,list)) else ("" if v is None else v))' scenarios.json "$scenario" "$1"; }
fixture=$(field fixture)
runs=$(field runs); runs=${runs:-1}
[ -n "$fixture" ] || { echo "unknown scenario: $scenario" >&2; exit 2; }

# Fake credentials, made up per run: they must never show up in any log.
tmdb_key=$(openssl rand -hex 16)                  # 32 chars: TMDB v3 key
b64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
tmdb_token="eyJhbGciOiJIUzI1NiJ9.$(openssl rand 96 | b64url).$(openssl rand 32 | b64url)" # TMDB v4 API Read Access Token (a JWT)
tvdb_v3_key=$(openssl rand -hex 16 | tr a-f A-F)  # 32 chars: legacy TVDB key (v3)
tvdb_pin=$(openssl rand -hex 4 | tr a-f A-F)      # 8 chars: TVDB v4 PIN
tvdb_app_key=17e55156-4eff-4a8b-950f-96f805e15878 # UpdateTool's TVDB v4 application key

out=$e2e/out/$scenario
rm -rf "$out"
mkdir -p "$out/certs" "$out/mock" "$out/config" "$out/plexdata/Plug-in Support/Databases"
net=updatetool-e2e-$scenario-$$
mock=$net-mock
tool=$net-tool
uid="$(id -u):$(id -g)"

cleanup() {
    docker rm -f "$mock" "$tool" >/dev/null 2>&1 || true
    docker network rm "$net" >/dev/null 2>&1 || true
}
trap cleanup EXIT

echo "== $scenario: fixture $fixture, image $image"

# --- TLS: a CA for this run and a certificate for every mocked host ---
hosts=(api.themoviedb.org api.thetvdb.com api4.thetvdb.com)
san=$(printf 'DNS:%s,' "${hosts[@]}"); san=${san%,}
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj "/CN=UpdateTool e2e CA" \
    -keyout "$out/certs/ca.key" -out "$out/certs/ca.pem" 2>/dev/null
openssl req -newkey rsa:2048 -nodes -subj "/CN=api.themoviedb.org" \
    -keyout "$out/certs/mock.key" -out "$out/certs/mock.csr" 2>/dev/null
openssl x509 -req -in "$out/certs/mock.csr" -CA "$out/certs/ca.pem" -CAkey "$out/certs/ca.key" -CAcreateserial \
    -days 1 -extfile <(printf 'subjectAltName=%s\nextendedKeyUsage=serverAuth\n' "$san") -out "$out/certs/mock.pem" 2>/dev/null
# The JRE's default trust store (for the real IMDb) plus the e2e CA (for the mock). keytool
# comes from the image's own JRE: nothing Java is needed on the host.
docker run --rm --platform "$platform" --user "$uid" -v "$out/certs:/certs" --entrypoint bash "$image" -c \
    'cp "$JAVA_HOME/lib/security/cacerts" /certs/truststore.p12 && chmod u+w /certs/truststore.p12 &&
     keytool -importcert -noprompt -alias e2e-ca -file /certs/ca.pem -keystore /certs/truststore.p12 -storepass changeit' >/dev/null

# --- The Plex database, built from the fixture with Plex's SQLite ---
sql="/e2e/fixtures/$fixture.sql"
patches=$(field patches | python3 -I -c 'import json,sys; t=sys.stdin.read().strip(); print(" ".join(json.loads(t)) if t else "")')
for p in $patches; do
    sql="$sql /e2e/fixtures/$p.sql"
done
sql="$sql /e2e/fixtures/reset-ratings.sql"
db_dir="$out/plexdata/Plug-in Support/Databases"
plex_sqlite() {
    docker run --rm --platform "$platform" --user "$uid" -v "$e2e:/e2e:ro" -v "$db_dir:/db" --entrypoint bash "$image" -c "$1"
}
# A copy of the database with everything from the WAL in it, for assert.py.
snapshot() {
    plex_sqlite "'/usr/app/plexsqlitedriver/Plex SQLite' /db/com.plexapp.plugins.library.db 'PRAGMA wal_checkpoint(TRUNCATE);' >/dev/null"
    cp "$db_dir/com.plexapp.plugins.library.db" "$1"
}
plex_sqlite "set -e; for f in $sql; do '/usr/app/plexsqlitedriver/Plex SQLite' /db/com.plexapp.plugins.library.db < \$f >/dev/null; done"
snapshot "$out/before.db"

# --- Network and mock ---
docker network create "$net" >/dev/null
alias_args=(); for h in "${hosts[@]}"; do alias_args+=(--network-alias "$h"); done
docker run -d --name "$mock" --network "$net" "${alias_args[@]}" --user "$uid" \
    --sysctl net.ipv4.ip_unprivileged_port_start=0 \
    -v "$e2e:/e2e:ro" -v "$out/mock:/out" -v "$out/certs:/certs:ro" \
    -e FIXTURE="$fixture" -e PATCHES="$patches" -e OUT=/out -e TLS_CERT=/certs/mock.pem -e TLS_KEY=/certs/mock.key \
    -e TMDB_KEY="$tmdb_key" -e TMDB_TOKEN="$tmdb_token" -e TVDB_V3_KEY="$tvdb_v3_key" -e TVDB_PIN="$tvdb_pin" -e TVDB_APP_KEY="$tvdb_app_key" \
    "$mock_image" python3 -I /e2e/mock/server.py >/dev/null
for _ in $(seq 50); do
    docker logs "$mock" 2>&1 | grep -q "serving fixture" && break
    sleep 0.2
done

# --- UpdateTool ---
env_args=(-e "CAPABILITIES=ON_DEMAND")
while IFS='=' read -r k v; do
    [ -z "$k" ] && continue
    if [ "$k" = CAPABILITIES ]; then env_args[1]="CAPABILITIES=ON_DEMAND;$v"; else env_args+=(-e "$k=$v"); fi
done < <(python3 -I -c 'import json,sys; [print(f"{k}={v}") for k,v in json.load(open(sys.argv[1]))[sys.argv[2]]["env"].items()]' scenarios.json "$scenario")
for k in $(field keys | python3 -I -c 'import json,sys; print(" ".join(json.loads(sys.stdin.read())))'); do
    case $k in
        tmdb) env_args+=(-e "TMDB_API_KEY=$tmdb_key") ;;
        tmdb_v4) env_args+=(-e "TMDB_API_KEY=$tmdb_token") ;;
        tvdb_v3) env_args+=(-e "TVDB_API_KEY=$tvdb_v3_key") ;;
        tvdb_pin) env_args+=(-e "TVDB_API_KEY=$tvdb_pin") ;;
    esac
done

status=0
between=$(field between_runs | python3 -I -c 'import json,sys; t=sys.stdin.read().strip(); print(" ".join("/e2e/fixtures/%s.sql" % p for p in json.loads(t)) if t else "")')
for run in $(seq "$runs"); do
    if [ "$run" -gt 1 ] && [ -n "$between" ]; then
        # Changes Plex makes between two runs (e.g. a corrected match).
        plex_sqlite "set -e; for f in $between; do '/usr/app/plexsqlitedriver/Plex SQLite' /db/com.plexapp.plugins.library.db < \$f >/dev/null; done"
    fi
    : > "$out/mock/requests.jsonl"
    docker run -d --name "$tool" --platform "$platform" --network "$net" --user "$uid" \
        -v "$out/plexdata:/plexdata" -v "$out/config:/config" -v "$out/certs:/certs:ro" \
        -e JAVA_TOOL_OPTIONS="-Djavax.net.ssl.trustStore=/certs/truststore.p12 -Djavax.net.ssl.trustStorePassword=changeit -Djavax.net.ssl.trustStoreType=PKCS12" \
        "${env_args[@]}" "$image" >/dev/null
    ( sleep 900 && docker kill "$tool" ) >/dev/null 2>&1 & killer=$!
    code=$(docker wait "$tool")
    kill "$killer" 2>/dev/null || true
    docker logs "$tool" > "$out/updatetool-run$run.log" 2>&1
    docker rm -f "$tool" >/dev/null
    cp "$out/mock/requests.jsonl" "$out/requests-run$run.jsonl"
    snapshot "$out/after-run$run.db"
    echo "   run $run: exit code $code, $(wc -l < "$out/requests-run$run.jsonl" | tr -d ' ') mock request(s)"
    [ "$code" = 0 ] || status=1
done
docker logs "$mock" > "$out/mock.log" 2>&1

python3 -I "$e2e/assert.py" "$e2e" "$scenario" "$out" "$tmdb_key" "$tvdb_v3_key" "$tvdb_pin" "$tmdb_token" || status=1
[ $status -eq 0 ] && echo "== $scenario: PASSED" || { echo "== $scenario: FAILED (logs in $out)"; tail -40 "$out/updatetool-run$runs.log"; }
exit $status
