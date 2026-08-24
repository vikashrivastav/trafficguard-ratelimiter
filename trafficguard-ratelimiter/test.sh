#!/usr/bin/env bash
# Runs the dependency-free verification suite (com.scaleops.ratelimiter.RateLimiterTestSuite).
set -euo pipefail
cd "$(dirname "$0")"

if ! command -v java >/dev/null 2>&1; then
    for candidate in "$HOME"/.jdk/*/bin "/usr/lib/jvm"/*/bin; do
        if [ -x "$candidate/java" ]; then
            export PATH="$candidate:$PATH"
            break
        fi
    done
fi

if [ ! -d out ] || [ -z "$(find out -name '*.class' -print -quit 2>/dev/null)" ]; then
    ./build.sh
fi

java -cp out com.scaleops.ratelimiter.RateLimiterTestSuite
