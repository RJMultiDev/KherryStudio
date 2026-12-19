#!/usr/bin/env bash
set -eu
db="${XDG_DATA_HOME:?}/KherryStudio/studio.db"
[[ ! -e "$db" ]]
"$1" &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
for attempt in {1..30}; do
    sleep 1
    kill -0 "$pid"
    if [[ -f "$db" ]] && [[ $(sqlite3 -readonly "$db" "SELECT count(*) FROM sqlite_master WHERE type='table' AND name IN ('conversations','messages');") == 2 ]]; then
        [[ $(sqlite3 -readonly "$db" 'PRAGMA quick_check;') == ok ]]
        sleep 2
        kill -0 "$pid"
        exit 0
    fi
done
exit 1
