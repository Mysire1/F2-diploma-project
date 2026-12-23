#!/usr/bin/env bash
# Runs a module's JMH benchmarks and stores raw results with the environment description in
# experiments/<date>-<name>/.
# Usage: tools/jmh.sh <gradle-module> <experiment-name>
#   tools/jmh.sh matching-core jmh-matching     (SRS-NFR-PERF-03)
#   tools/jmh.sh scoring-service jmh-montecarlo (SRS-NFR-PERF-05)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MODULE="${1:?gradle module, e.g. matching-core}"
NAME="${2:?experiment name, e.g. jmh-matching}"
DIR="$ROOT/experiments/$(date +%F)-$NAME"
mkdir -p "$DIR"

cd "$ROOT"
./gradlew ":$MODULE:jmh" --no-daemon --rerun-tasks | tee "$DIR/jmh-console.log"
cp "src/$MODULE/build/results/jmh/results.json" "$DIR/results.json"

cpu="$(sysctl -n machdep.cpu.brand_string 2>/dev/null || grep -m1 'model name' /proc/cpuinfo | cut -d: -f2- || echo n/a)"
mem_bytes="$(sysctl -n hw.memsize 2>/dev/null || awk '/MemTotal/ {print $2 * 1024}' /proc/meminfo || echo 0)"
java_version="$(python3 -I -c "import json,sys; r=json.load(open(sys.argv[1])); print(r[0]['vmName'], r[0]['vmVersion'], r[0]['jdkVersion'])" "$DIR/results.json")"
jvm_args="$(python3 -I -c "import json,sys; r=json.load(open(sys.argv[1])); print(' '.join(r[0]['jvmArgs']))" "$DIR/results.json")"

cat > "$DIR/environment.md" <<MD
# Середовище експерименту ${NAME}

| Параметр | Значення |
| --- | --- |
| CPU | ${cpu} |
| RAM | $((mem_bytes / 1024 / 1024 / 1024)) ГіБ |
| ОС | $(uname -sr) ($(uname -m)) |
| JVM | ${java_version} |
| Прапорці JVM | \`${jvm_args}\` |
| JMH | $(python3 -I -c "import json,sys; print(json.load(open(sys.argv[1]))[0]['jmhVersion'])" "$DIR/results.json") |
| Git | $(git describe --always --dirty) |

Бенчмарк запущено на робочій машині; інші процеси під час вимірювання не контролювалися.
MD
echo "Results: $DIR"
