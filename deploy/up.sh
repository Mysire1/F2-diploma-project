#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
compose=(docker compose --project-directory deploy -f deploy/docker-compose.yml)

started=$(date +%s)
"${compose[@]}" build
built=$(date +%s)
"${compose[@]}" up -d --wait --wait-timeout 300
ready=$(date +%s)

echo "images built in $((built - started)) s; system ready in $((ready - built)) s; total $((ready - started)) s"
"${compose[@]}" ps --format 'table {{.Service}}\t{{.Status}}'
