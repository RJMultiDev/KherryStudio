#!/usr/bin/env bash
set -eu
dir="$(cd "$(dirname "$0")" && pwd)"
export LD_LIBRARY_PATH="$dir${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
exec "$dir/KherryStudio" "$@"
