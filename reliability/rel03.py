#!/usr/bin/env python3
import csv
import os
import sys
import threading
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from common import (SEED, api, confirm_payment, container, docker, ledger_invariants, now, open_campaign,
                    password_token, psql)

SERVICES = ["campaign-service", "ledger-service", "psp-stub", "api-gateway", "notification-service"]
INVESTMENTS = 40
LIMIT_SECONDS = 30


def run(service, demo_password):
    campaign = open_campaign(f"REL-03 {service}", 1_000_000_000, demo_password)
    tokens = [password_token(u) for u in SEED["users"][:10]]
    created = []
    errors = []

    def investor_loop(index):
        token = tokens[index % len(tokens)]
        for i in range(INVESTMENTS // 10):
            for attempt in range(60):
                status, body = api(token, "POST", f"/api/v1/campaigns/{campaign}/investments", {"amountMinor": 100000},
                                   f"rel03-{service}-{index}-{i}")
                if status in (200, 201):
                    created.append((token, body["id"]))
                    break
                time.sleep(1)
            else:
                errors.append(("create", index, i))

    def confirm_loop():
        confirmed = set()
        deadline = now() + 180
        while now() < deadline and len(confirmed) < INVESTMENTS:
            for token, investment in list(created):
                if investment in confirmed:
                    continue
                status, body = api(token, "GET", f"/api/v1/investments/{investment}")
                if status == 200 and body.get("paymentUrl") and body["status"] == "PAYMENT_PENDING":
                    if confirm_payment(body["paymentUrl"]) == 200:
                        confirmed.add(investment)
                elif status == 200 and body["status"] in ("CONFIRMED", "FAILED", "CANCELLED"):
                    confirmed.add(investment)
            time.sleep(0.5)

    threads = [threading.Thread(target=investor_loop, args=(k,)) for k in range(10)]
    confirmer = threading.Thread(target=confirm_loop)
    for t in threads:
        t.start()
    confirmer.start()
    time.sleep(3)
    killed_at = now()
    docker("kill", "--signal", "SIGKILL", container(service))
    docker("start", container(service))
    restarted_at = now()
    for t in threads:
        t.join()
    confirmer.join()
    converged_at = None
    deadline = now() + 120
    while now() < deadline:
        campaign_state = psql("campaign", f"SELECT count(*) FILTER (WHERE status = 'CONFIRMED'),"
                                          f" count(*) FILTER (WHERE status IN ('RESERVED', 'PAYMENT_PENDING')),"
                                          f" coalesce(sum(amount_minor) FILTER (WHERE status = 'CONFIRMED'), 0)"
                                          f" FROM investments WHERE campaign_id = '{campaign}'").split("|")
        escrow = psql("ledger", f"SELECT coalesce(sum(balance_minor), 0) FROM accounts WHERE account_type = 'ESCROW'"
                                f" AND owner_id = '{campaign}'") or "0"
        sagas_open = psql("ledger", "SELECT count(*) FROM saga_instances WHERE status NOT IN ('COMPLETED', 'COMPENSATED', 'REFUNDED')"
                                    f" AND (payload ->> 'campaignId') = '{campaign}'")
        if int(campaign_state[1]) == 0 and int(sagas_open) == 0 and int(campaign_state[2]) == int(escrow):
            converged_at = now()
            break
        time.sleep(0.5)
    invariants = ledger_invariants()
    return {"service": service, "investments": len(created), "create_errors": len(errors),
            "confirmed": int(campaign_state[0]), "pending": int(campaign_state[1]),
            "confirmed_sum_minor": int(campaign_state[2]), "escrow_minor": int(escrow),
            "downtime_seconds": round(restarted_at - killed_at, 2),
            "convergence_after_restart_seconds": round(converged_at - restarted_at, 2) if converged_at else None,
            "within_limit": bool(converged_at and converged_at - restarted_at <= LIMIT_SECONDS), **invariants}


def main(demo_password, out):
    rows = []
    for service in SERVICES:
        row = run(service, demo_password)
        print(row, flush=True)
        rows.append(row)
        time.sleep(5)
    with open(out, "w", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
