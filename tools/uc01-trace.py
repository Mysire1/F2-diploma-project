#!/usr/bin/env python3
import json
import os
import sys
import time
from datetime import datetime, timedelta, timezone

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from crowdinvest_client import api, fetch, login

VERIFIER = "0195f0a0-0000-7000-8000-000000000003"


def main(password):
    issuer, admin, investor = login("issuer", password), login("admin", password), login("investor", password)
    deadline = (datetime.now(timezone.utc) + timedelta(days=30)).strftime("%Y-%m-%dT%H:%M:%SZ")
    status, campaign = api(issuer, "POST", "/api/v1/campaigns", {
        "title": "Пшениця UC-01", "contractType": "FORWARD", "targetAmountMinor": 10000000,
        "sharePriceMinor": 100000, "fundingDeadline": deadline,
        "terms": {"productUnit": "kg", "productQuantityMilli": 5000000, "discountBp": 1500},
        "issuer": {"legalName": "ФГ Колос", "regionCode": "UA-73", "industryCode": "01.11", "foundedOn": "2019-04-01"},
        "stages": [{"title": "Посів", "trancheBp": 3000, "verifierId": VERIFIER},
                   {"title": "Збір", "trancheBp": 7000, "verifierId": VERIFIER}]})
    print("create campaign", status)
    campaign_id = campaign["id"]
    print("open", api(admin, "POST", f"/api/v1/campaigns/{campaign_id}/transitions",
                      {"targetStatus": "FUNDRAISING", "reason": "UC-01"})[0])
    started = time.time()
    status, investment = api(investor, "POST", f"/api/v1/campaigns/{campaign_id}/investments",
                             {"amountMinor": 200000}, "uc01-key-" + os.urandom(6).hex())
    print("invest", status)
    investment_id = investment["id"]
    current = investment
    for _ in range(30):
        _, current = api(investor, "GET", f"/api/v1/investments/{investment_id}")
        if current.get("paymentUrl"):
            break
        time.sleep(1)
    payment_id = current["paymentUrl"].rstrip("/").split("/")[-1]
    print("confirm", fetch(f"http://localhost:8090/pay/{payment_id}/confirm", {"x": "1"})[0])
    for _ in range(30):
        _, current = api(investor, "GET", f"/api/v1/investments/{investment_id}")
        if current["status"] in ("CONFIRMED", "FAILED", "CANCELLED"):
            break
        time.sleep(1)
    print("final", current["status"], "after", round(time.time() - started, 1), "s")
    print(json.dumps({"campaignId": campaign_id, "investmentId": investment_id, "status": current["status"]}))


if __name__ == "__main__":
    main(sys.argv[1])
