#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"
scenario="$1"
out="${2:-$(pwd)/../experiments/$(date +%F)-load}"
mkdir -p "$out"
project="${COMPOSE_PROJECT_NAME:-crowdinvest}"
image="grafana/k6:1.8.3"

docker run --rm --network "${project}_default" -v "$(pwd):/scripts:ro" -v "$out:/out" -w /scripts \
  "$image" run --summary-trend-stats "avg,min,med,p(90),p(95),p(99),max" "/scripts/${scenario}.js"
