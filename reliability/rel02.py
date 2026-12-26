#!/usr/bin/env python3
import csv
import json
import os
import random
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from common import container, docker, ledger_invariants, psql

TOPICS = ["campaign.events", "ledger.events", "matching.events", "distribution.events"]
SHARE = 0.10
BOOTSTRAP = "kafka:19092"


def kafka(*args, stdin=None):
    return docker("exec", "-i", container("kafka"), *args, stdin=stdin)


def snapshot():
    return {
        "journal_entries": int(psql("ledger", "SELECT count(*) FROM journal_entries")),
        "postings": int(psql("ledger", "SELECT count(*) FROM postings")),
        "sagas": int(psql("ledger", "SELECT count(*) FROM saga_instances")),
        "tranches": int(psql("ledger", "SELECT count(*) FROM escrow_tranches")),
        "investments_confirmed": int(psql("campaign", "SELECT count(*) FROM investments WHERE status = 'CONFIRMED'")),
        "investments_total": int(psql("campaign", "SELECT count(*) FROM investments")),
        "payouts": int(psql("distribution", "SELECT count(*) FROM payouts")),
    }


def dump(topic):
    result = kafka("/opt/kafka/bin/kafka-console-consumer.sh", "--bootstrap-server", BOOTSTRAP, "--topic", topic,
                   "--from-beginning", "--timeout-ms", "15000", "--property", "print.key=true",
                   "--property", "key.separator=\t")
    return [line for line in result.stdout.splitlines() if "\t" in line]


def republish(topic, records):
    payload = "\n".join(records) + "\n"
    result = kafka("/opt/kafka/bin/kafka-console-producer.sh", "--bootstrap-server", BOOTSTRAP, "--topic", topic,
                   "--property", "parse.key=true", "--property", "key.separator=\t", stdin=payload)
    if result.returncode != 0:
        raise RuntimeError(result.stderr)


def main(out, wait_seconds="60"):
    random.seed(20261226)
    before = snapshot()
    rows = []
    for topic in TOPICS:
        records = dump(topic)
        duplicates = random.sample(records, max(1, int(len(records) * SHARE))) if records else []
        if duplicates:
            republish(topic, duplicates)
        rows.append({"topic": topic, "records": len(records), "duplicates": len(duplicates)})
        print(rows[-1], flush=True)
    time.sleep(int(wait_seconds))
    after = snapshot()
    invariants = ledger_invariants()
    with open(out, "w", newline="") as f:
        writer = csv.writer(f)
        writer.writerow(["topic", "records", "duplicates_published"])
        for row in rows:
            writer.writerow([row["topic"], row["records"], row["duplicates"]])
        writer.writerow([])
        writer.writerow(["counter", "before", "after"])
        for key in before:
            writer.writerow([key, before[key], after[key]])
        writer.writerow([])
        for key, value in invariants.items():
            writer.writerow([key, value])
    print(json.dumps({"before": before, "after": after, "invariants": invariants}))


if __name__ == "__main__":
    main(*sys.argv[1:])
