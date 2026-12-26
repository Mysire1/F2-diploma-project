import json
import os
import subprocess
import sys
import time
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "tools"))
from crowdinvest_client import KC, api, fetch, login

PROJECT = os.environ.get("COMPOSE_PROJECT_NAME", "crowdinvest")
SEED = json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "loadtest", "seed.json")))
VERIFIER = "0195f0a0-0000-7000-8000-000000000003"


def container(service):
    return f"{PROJECT}-{service}-1"


def docker(*args, stdin=None, check=False):
    return subprocess.run(["docker", *args], input=stdin, capture_output=True, text=True, check=check)


def psql(db, sql):
    result = docker("exec", "-i", container(f"{db}-db"), "psql", "-U", db, "-d", db, "-At", "-c", sql)
    if result.returncode != 0:
        raise RuntimeError(result.stderr)
    return result.stdout.strip()


def password_token(username):
    body = urllib.parse.urlencode({"grant_type": "password", "client_id": "loadtest", "username": username,
                                   "password": SEED["password"]}).encode()
    with urllib.request.urlopen(urllib.request.Request(KC + "/token", body)) as response:
        return json.load(response)["access_token"]


def open_campaign(title, target, demo_password):
    issuer, admin = login("issuer", demo_password), login("admin", demo_password)
    deadline = (datetime.now(timezone.utc) + timedelta(days=60)).strftime("%Y-%m-%dT%H:%M:%SZ")
    status, body = api(issuer, "POST", "/api/v1/campaigns", {
        "title": title, "contractType": "REVENUE_SHARE", "targetAmountMinor": target, "sharePriceMinor": 100000,
        "fundingDeadline": deadline, "terms": {"revenueShareBp": 800, "returnCapBp": 15000},
        "issuer": {"legalName": "ТОВ Навантаження", "regionCode": "UA-80", "industryCode": "10.71",
                   "foundedOn": "2018-01-15"},
        "stages": [{"title": "Етап", "trancheBp": 10000, "verifierId": VERIFIER}]})
    assert status == 201, body
    status, body2 = api(admin, "POST", f"/api/v1/campaigns/{body['id']}/transitions", {"targetStatus": "FUNDRAISING"})
    assert status == 200, body2
    return body["id"]


def confirm_payment(payment_url):
    payment_id = payment_url.rstrip("/").split("/")[-1]
    return fetch(f"http://localhost:8090/pay/{payment_id}/confirm", {"x": "1"})[0]


def ledger_invariants():
    unbalanced = psql("ledger", "SELECT count(*) FROM (SELECT entry_id FROM postings GROUP BY entry_id"
                                " HAVING sum(amount_minor) <> 0) x")
    total = psql("ledger", "SELECT coalesce(sum(amount_minor), 0) FROM postings")
    drift = psql("ledger", "SELECT count(*) FROM accounts a WHERE a.balance_minor <> (SELECT coalesce(sum(p.amount_minor),"
                           " 0) FROM postings p WHERE p.account_id = a.id)")
    return {"unbalanced_entries": int(unbalanced), "postings_sum": int(total), "balance_drift_accounts": int(drift)}


def now():
    return time.time()
