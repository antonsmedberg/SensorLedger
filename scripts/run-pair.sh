#!/usr/bin/env bash
# Exercise the packaged applications in an isolated, temporary directory.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
relay_dir=$(cd "${1:-../MineRelay}" && pwd)
relay="$relay_dir/target/minerelay-1.0.0-cli.jar"
server="$PWD/target/sensor-ledger-1.0.0.jar"
frame="$relay_dir/target/example.frame"
for file in "$relay" "$server" "$frame"; do
    test -r "$file" || { echo "Missing build output: $file" >&2; exit 1; }
done

work=$(mktemp -d)
pid=
stop_server() {
    if [[ -n "$pid" ]]; then
        kill "$pid" 2>/dev/null || true
        wait "$pid" || true
        pid=
    fi
}
cleanup() {
    stop_server
    rm -rf "$work"
}
trap cleanup EXIT
cd "$work"
export LEDGER_INGEST_TOKEN LEDGER_READ_TOKEN LEDGER_ORIGIN
LEDGER_INGEST_TOKEN=$(openssl rand -hex 32)
LEDGER_READ_TOKEN=$(openssl rand -hex 32)

start_server() {
    java -jar "$server" --server.port=0 > server.log 2>&1 &
    pid=$!
    for _ in {1..120}; do
        port=$(sed -nE 's/.*Tomcat started on port ([0-9]+).*/\1/p' server.log | head -1)
        if [[ -n "$port" ]]; then
            LEDGER_ORIGIN="http://127.0.0.1:$port"
            return
        fi
        kill -0 "$pid" 2>/dev/null || break
        sleep 0.25
    done
    echo "Server did not start" >&2
    exit 1
}
gateway() {
    env -u LEDGER_READ_TOKEN java -jar "$relay" "$@"
}
check_reading() {
    printf 'header = "Authorization: Bearer %s"\n' "$LEDGER_READ_TOKEN" |
        curl -q --noproxy '*' --fail --silent --show-error --max-time 5 --config - "$LEDGER_ORIGIN/v1/readings/42/latest" |
        jq -e '. == {"assetId":42,"sequence":7,"observedAtMs":1797854400000,"temperatureCentiC":-1250,"vibrationUmPerS":3120}'
}

start_server
stop_server
gateway enqueue < "$frame" | grep -Fx SAVED
if gateway flush > outage.log; then
    echo "Expected a temporary connection failure" >&2
    exit 1
fi
grep -F 'stoppedBy=RETRY_LATER' outage.log
gateway status | grep -Fx 'Depth(pending=1, quarantined=0)'
start_server
gateway flush | grep -Fx 'Depth(pending=0, quarantined=0)'
check_reading
stop_server
start_server
check_reading
gateway enqueue < "$frame" | grep -Fx SAVED
gateway flush | grep -Fx 'Batch(delivered=1, rejected=0, stoppedBy=null)'
check_reading
echo "Passed: offline buffering, delivery, restart and replay."
