#!/usr/bin/env python3
import csv
import os
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from common import SEED, api, container, docker, now, password_token

ORDERS = 50
LIMIT_SECONDS = 60


def ready():
    result = docker("exec", container("matching-engine"), "curl", "-fsS",
                    "http://localhost:8080/actuator/health/readiness")
    return result.returncode == 0


def main(out, runs="3"):
    rows = []
    instrument = SEED["instrument"]
    for run in range(1, int(runs) + 1):
        token = password_token(SEED["users"][run % len(SEED["users"])])
        resting = []
        for i in range(ORDERS):
            status, body = api(token, "POST", f"/api/v1/instruments/{instrument}/orders",
                               {"side": "SELL", "type": "LIMIT", "priceMinor": 99_000_000 + run * 1000 + i,
                                "quantity": 1}, f"rel04-{run}-{i}-{int(time.time())}")
            if status == 202:
                resting.append(body["id"])
        time.sleep(2)
        killed_at = now()
        docker("kill", "--signal", "SIGKILL", container("matching-engine"))
        docker("start", container("matching-engine"))
        restarted_at = now()
        while not ready():
            time.sleep(0.2)
        ready_at = now()
        token = password_token(SEED["users"][run % len(SEED["users"])])
        cancelled = 0
        for order in resting:
            for _ in range(50):
                status, _ = api(token, "DELETE", f"/api/v1/instruments/{instrument}/orders/{order}")
                if status == 200:
                    cancelled += 1
                    break
                if status in (404, 409):
                    break
                time.sleep(0.2)
        restored_at = now()
        row = {"run": run, "resting_orders": len(resting), "recovered_and_cancelled": cancelled,
               "ready_after_restart_seconds": round(ready_at - restarted_at, 2),
               "rto_seconds": round(restored_at - killed_at, 2),
               "within_limit": restored_at - killed_at <= LIMIT_SECONDS and cancelled == len(resting)}
        print(row, flush=True)
        rows.append(row)
        time.sleep(5)
    with open(out, "w", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)


if __name__ == "__main__":
    main(*sys.argv[1:])
