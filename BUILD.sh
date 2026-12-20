#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")"
mkdir -p bin
g++ -std=c++17 -O2 -Wall -Wextra src/engine.cpp -ldl -o bin/engine
echo "Native engine built. Precompiled Java JAR is included."
