#!/usr/bin/env python3
import json
import os
import subprocess
import sys
import uuid
from datetime import datetime, timedelta, timezone

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "tools"))
from crowdinvest_client import api, login

PROJECT = os.environ.get("COMPOSE_PROJECT_NAME", "crowdinvest")
USERS = int(os.environ.get("LOADTEST_USERS", "20"))
USER_PASSWORD = os.environ.get("LOADTEST_PASSWORD", "loadtest-password-2027")
VERIFIER = "0195f0a0-0000-7000-8000-000000000003"
PLATFORM = "00000000-0000-0000-0000-000000000000"
SHARE_PRICE = 100000
INVEST_CAMPAIGNS = 4
SPIKE_TARGET = 5000 * SHARE_PRICE
SEED_CASH = 10_000_000_000
SEED_SHARES = 100_000

AUDIENCES = ["api-gateway", "campaign-service", "matching-engine", "scoring-service", "portfolio-service",
             "distribution-service"]


def docker(*args, stdin=None):
    return subprocess.run(["docker", "exec", "-i", *args], input=stdin, capture_output=True, text=True, check=False)


def kcadm(*args):
    result = docker(f"{PROJECT}-keycloak-1", "/opt/keycloak/bin/kcadm.sh", *args)
    return result.returncode, result.stdout + result.stderr


def prepare_keycloak(admin_password):
    code, out = kcadm("config", "credentials", "--server", "http://localhost:8180", "--realm", "master",
                      "--user", "admin", "--password", admin_password)
    if code != 0:
        sys.exit("kcadm login failed: " + out)
    mappers = [{"name": "audience-" + a, "protocol": "openid-connect", "protocolMapper": "oidc-audience-mapper",
                "config": {"included.custom.audience": a, "access.token.claim": "true"}} for a in AUDIENCES]
    client = {"clientId": "loadtest", "enabled": True, "publicClient": True, "standardFlowEnabled": False,
              "directAccessGrantsEnabled": True, "fullScopeAllowed": True, "protocolMappers": mappers}
    kcadm("create", "clients", "-r", "crowdinvest", "-b", json.dumps(client))
    users = []
    for i in range(1, USERS + 1):
        name = f"lt-investor-{i:02d}"
        kcadm("create", "users", "-r", "crowdinvest", "-s", "username=" + name, "-s", "enabled=true",
              "-s", f"email={name}@crowdinvest.local", "-s", "emailVerified=true", "-s", "firstName=Load",
              "-s", f"lastName=Test{i:02d}")
        kcadm("set-password", "-r", "crowdinvest", "--username", name, "--new-password", USER_PASSWORD)
        kcadm("add-roles", "-r", "crowdinvest", "--uusername", name, "--rolename", "investor")
        _, out = kcadm("get", "users", "-r", "crowdinvest", "-q", "username=" + name, "--fields", "id")
        users.append({"username": name, "id": json.loads(out)[0]["id"]})
    return users


def campaign(issuer, admin, title, target):
    deadline = (datetime.now(timezone.utc) + timedelta(days=60)).strftime("%Y-%m-%dT%H:%M:%SZ")
    status, body = api(issuer, "POST", "/api/v1/campaigns", {
        "title": title, "contractType": "REVENUE_SHARE", "targetAmountMinor": target, "sharePriceMinor": SHARE_PRICE,
        "fundingDeadline": deadline, "terms": {"revenueShareBp": 800, "returnCapBp": 15000},
        "issuer": {"legalName": "ТОВ Навантаження", "regionCode": "UA-80", "industryCode": "10.71",
                   "foundedOn": "2018-01-15"},
        "stages": [{"title": "Етап", "trancheBp": 10000, "verifierId": VERIFIER}]})
    if status != 201:
        sys.exit(f"campaign creation failed: {status} {body}")
    status, body2 = api(admin, "POST", f"/api/v1/campaigns/{body['id']}/transitions",
                        {"targetStatus": "FUNDRAISING", "reason": "load test"})
    if status != 200:
        sys.exit(f"campaign opening failed: {status} {body2}")
    return body["id"]


def seed_ledger(users, instrument):
    statements = []

    def account(owner, owner_type, account_type, instrument_id, currency):
        inst = "NULL" if instrument_id is None else f"'{instrument_id}'"
        cur = "NULL" if currency is None else f"'{currency}'"
        statements.append(f"""INSERT INTO accounts (id, owner_id, owner_type, account_type, instrument_id, currency,
            balance_minor, created_at) VALUES ('{uuid.uuid4()}', '{owner}', '{owner_type}', '{account_type}', {inst},
            {cur}, 0, now()) ON CONFLICT ON CONSTRAINT accounts_owner_type_currency_instrument_uk DO NOTHING;""")
        return (f"(SELECT id FROM accounts WHERE owner_id = '{owner}' AND account_type = '{account_type}'"
                f" AND instrument_id IS NOT DISTINCT FROM {inst} AND currency IS NOT DISTINCT FROM {cur})")

    def transfer(source, target, amount):
        entry = uuid.uuid4()
        statements.append(f"INSERT INTO journal_entries VALUES ('{entry}', 'INVESTMENT', '{entry}', 'seed:{entry}', now());")
        statements.append(f"INSERT INTO postings (entry_id, account_id, amount_minor, created_at) VALUES ('{entry}', {source}, {-amount}, now());")
        statements.append(f"INSERT INTO postings (entry_id, account_id, amount_minor, created_at) VALUES ('{entry}', {target}, {amount}, now());")
        statements.append(f"UPDATE accounts SET balance_minor = balance_minor - {amount} WHERE id = {source};")
        statements.append(f"UPDATE accounts SET balance_minor = balance_minor + {amount} WHERE id = {target};")

    statements.append("BEGIN;")
    cash_clearing = account(PLATFORM, "PLATFORM", "CLEARING", None, "UAH")
    share_clearing = account(PLATFORM, "PLATFORM", "CLEARING", instrument, None)
    for user in users:
        transfer(cash_clearing, account(user["id"], "INVESTOR", "CASH", None, "UAH"), SEED_CASH)
        transfer(share_clearing, account(user["id"], "INVESTOR", "SHARES", instrument, None), SEED_SHARES)
    statements.append("COMMIT;")
    result = docker(f"{PROJECT}-ledger-db-1", "psql", "-v", "ON_ERROR_STOP=1", "-U", "ledger", "-d", "ledger",
                    "-q", stdin="\n".join(statements))
    if result.returncode != 0:
        sys.exit("ledger seeding failed: " + result.stderr)


def main(demo_password, admin_password):
    users = prepare_keycloak(admin_password)
    issuer, admin = login("issuer", demo_password), login("admin", demo_password)
    invest = [campaign(issuer, admin, f"Навантаження {i + 1}", 10_000_000_000) for i in range(INVEST_CAMPAIGNS)]
    spike = campaign(issuer, admin, "Пік", SPIKE_TARGET)
    market = campaign(issuer, admin, "Вторинний ринок", 10_000_000_000)
    seed_ledger(users, market)
    seed = {"password": USER_PASSWORD, "users": [u["username"] for u in users], "investCampaigns": invest,
            "spikeCampaign": spike, "spikeTargetMinor": SPIKE_TARGET, "instrument": market}
    out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "seed.json")
    with open(out, "w") as f:
        json.dump(seed, f, indent=2)
    print("seed written to", out)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
