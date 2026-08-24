#!/usr/bin/env bash
# Compiles the TrafficGuard rate limiter (main sources + test suite).
# Uses plain javac - no Maven/Gradle needed. If `java`/`javac` are not on
# PATH, tries a few common install locations before giving up.
set -euo pipefail
cd "$(dirname "$0")"

find_jdk_bin() {
    if command -v javac >/dev/null 2>&1; then
        echo ""
        return 0
    fi
    for candidate in "$HOME"/.jdk/*/bin "/usr/lib/jvm"/*/bin; do
        if [ -x "$candidate/javac" ]; then
            echo "$candidate"
            return 0
        fi
    done
    return 1
}

if ! command -v javac >/dev/null 2>&1; then
    JDK_BIN="$(find_jdk_bin || true)"
    if [ -n "${JDK_BIN:-}" ]; then
        export PATH="$JDK_BIN:$PATH"
    fi
fi

if ! command -v javac >/dev/null 2>&1; then
    echo "javac not found on PATH. Install a JDK 17+ and re-run, e.g.:"
    echo "  pip install install-jdk && python3 -c \"import jdk; jdk.install('17')\""
    exit 1
fi

echo "Using: $(command -v javac) ($(javac -version 2>&1))"

rm -rf out
mkdir -p out

echo "Compiling main sources..."
find src/main/java -name '*.java' > /tmp/tg_main_sources.txt
javac -d out @/tmp/tg_main_sources.txt

echo "Compiling test sources..."
find src/test/java -name '*.java' > /tmp/tg_test_sources.txt
javac -cp out -d out @/tmp/tg_test_sources.txt

rm -f /tmp/tg_main_sources.txt /tmp/tg_test_sources.txt
echo "Build complete -> ./out"
