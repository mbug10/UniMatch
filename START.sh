#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")"
[ -x bin/engine ] || sh BUILD.sh
echo "Open http://127.0.0.1:18765 once the server is ready."
exec java -jar UniMatch.jar
