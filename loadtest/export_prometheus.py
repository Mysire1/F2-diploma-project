#!/usr/bin/env python3
import json
import sys
import urllib.parse
import urllib.request

PROMETHEUS = "http://127.0.0.1:9090"

QUERIES = {
    "gateway_p95_seconds": 'histogram_quantile(0.95, sum by (le) (rate(spring_cloud_gateway_requests_seconds_bucket[30s])))',
    "service_p95_seconds": 'histogram_quantile(0.95, sum by (le, job, uri) (rate(http_server_requests_seconds_bucket{uri=~"/api/v1/campaigns/\\\\{campaignId\\\\}/investments|/api/v1/instruments/\\\\{instrumentId\\\\}/orders"}[30s])))',
    "requests_per_second": 'sum by (job) (rate(http_server_requests_seconds_count{uri!~"/actuator.*"}[30s]))',
    "server_errors_per_second": 'sum by (job) (rate(http_server_requests_seconds_count{status=~"5.."}[30s]))',
    "process_cpu_usage": 'max by (job) (process_cpu_usage)',
    "heap_used_bytes": 'sum by (job) (jvm_memory_used_bytes{area="heap"})',
    "outbox_backlog": 'max by (job) (outbox_backlog)',
    "consumer_lag_max": 'max by (job) (kafka_consumer_fetch_manager_records_lag_max)',
    "hikari_pending": 'max by (job) (hikaricp_connections_pending)',
}


def query_range(expr, start, end, step):
    params = urllib.parse.urlencode({"query": expr, "start": start, "end": end, "step": step})
    with urllib.request.urlopen(f"{PROMETHEUS}/api/v1/query_range?{params}") as response:
        return json.load(response)["data"]["result"]


def main(start, end, out):
    data = {"start": int(start), "end": int(end), "step": 15, "series": {}}
    for name, expr in QUERIES.items():
        data["series"][name] = {"query": expr, "result": query_range(expr, start, end, 15)}
    with open(out, "w") as f:
        json.dump(data, f)
    print("written", out)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], sys.argv[3])
