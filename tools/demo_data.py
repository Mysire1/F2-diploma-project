#!/usr/bin/env python3
import os
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
sys.path.insert(0, os.path.join(ROOT, "loadtest"))
sys.path.insert(0, os.path.join(ROOT, "tools"))
from crowdinvest_client import api, fetch, login
from keycloak_admin import connect, ensure_user, release_totp, totp_credentials, user_id
from seed import seed_ledger

VERIFIER = "0195f0a0-0000-7000-8000-000000000003"
PSP = os.environ.get("PSP_URL", "http://localhost:8090")
DEMO_CASH = 20_000_000

WHEAT = {"productUnit": "кг", "productQuantityMilli": 120_000_000, "discountBp": 1_500}
BERRIES = {"productUnit": "кг", "productQuantityMilli": 8_000_000, "discountBp": 2_000}
HONEY = {"productUnit": "кг", "productQuantityMilli": 3_000_000, "discountBp": 1_800}

BUSINESSES = [
    ("demo-kolos", "ФГ «Буковинський колос»", "UA-77", "01.11", "2009-03-12", 1_250_000_000),
    ("demo-syr", "ТОВ «Карпатська сироварня»", "UA-46", "10.51", "2016-06-01", 640_000_000),
    ("demo-ovochi", "ФГ «Слобожанські овочі»", "UA-63", "01.13", "2012-04-20", 480_000_000),
    ("demo-sik", "ТОВ «Миколаївський сік»", "UA-48", "10.39", "2018-09-10", 310_000_000),
    ("demo-pekarnia", "ФОП Пекарня «Море хліба»", "UA-51", "10.71", "2021-02-15", 85_000_000),
]
OWN_BUSINESS = ("issuer", "ФГ «Черкаський сад»", "UA-71", "01.25", "2015-05-05", 420_000_000)

CAMPAIGNS = [
    ("demo-kolos", "Озима пшениця 2027", "FORWARD", 300_000_000, 100_000, WHEAT,
     [("Посів і добрива", 4_000), ("Збір урожаю", 6_000)], 2_200, 60_000_000),
    ("demo-syr", "Цех витриманих сирів", "REVENUE_SHARE", 180_000_000, 50_000,
     {"revenueShareBp": 900, "returnCapBp": 16_000},
     [("Обладнання", 5_000), ("Перша партія", 3_000), ("Вихід у мережі", 2_000)], 2_600, 45_000_000),
    ("demo-ovochi", "Теплиці під Харковом", "REVENUE_SHARE", 120_000_000, 100_000,
     {"revenueShareBp": 1_400, "returnCapBp": 20_000},
     [("Каркас теплиць", 6_000), ("Перший врожай", 4_000)], 4_500, 12_000_000),
    ("demo-sik", "Лінія соку прямого віджиму", "REVENUE_SHARE", 90_000_000, 50_000,
     {"revenueShareBp": 1_200, "returnCapBp": 18_000},
     [("Монтаж лінії", 7_000), ("Запуск продажів", 3_000)], 3_600, 20_000_000),
    ("demo-pekarnia", "Друга пекарня в Одесі", "REVENUE_SHARE", 60_000_000, 25_000,
     {"revenueShareBp": 1_000, "returnCapBp": 15_000},
     [("Ремонт приміщення", 5_000), ("Печі та відкриття", 5_000)], 2_800, 30_000_000),
]
OWN_CAMPAIGNS = [
    ("Мед із садів 2026", HONEY, "DISTRIBUTION", 40_000_000, 25_000),
    ("Малинник на 5 гектарів", BERRIES, "ESCROW", 80_000_000, 50_000),
    ("Сушарня для ягід", BERRIES, "DRAFT", 50_000_000, 50_000),
]


def expect(result, *statuses):
    status, body = result
    if status not in statuses:
        sys.exit(f"unexpected response {status}: {body}")
    return body


def create(token, business, title, contract, target, share_price, terms, stages):
    _, legal_name, region, industry, founded, _ = business
    deadline = (datetime.now(timezone.utc) + timedelta(days=90)).strftime("%Y-%m-%dT%H:%M:%SZ")
    return expect(api(token, "POST", "/api/v1/campaigns", {
        "title": title, "contractType": contract, "targetAmountMinor": target, "sharePriceMinor": share_price,
        "fundingDeadline": deadline, "terms": terms,
        "issuer": {"legalName": legal_name, "regionCode": region, "industryCode": industry, "foundedOn": founded},
        "stages": [{"title": t, "trancheBp": bp, "verifierId": VERIFIER} for t, bp in stages]}), 201)


def rate(admin, campaign_id, business, target_return, return_cap):
    _, _, region, industry, founded, revenue = business
    expect(api(admin, "PUT", f"/api/v1/campaigns/{campaign_id}/scoring-profile", {
        "foundedOn": founded, "annualRevenueMinor": revenue, "industryCode": industry, "regionCode": region,
        "targetReturnBp": target_return, "returnCapBp": return_cap}), 200)


def move(admin, campaign_id, *statuses):
    for status in statuses:
        expect(api(admin, "POST", f"/api/v1/campaigns/{campaign_id}/transitions",
                   {"targetStatus": status, "reason": "Демонстраційні дані"}), 200)


def invest(token, campaign_id, amount):
    investment = expect(api(token, "POST", f"/api/v1/campaigns/{campaign_id}/investments", {"amountMinor": amount},
                            "demo-" + os.urandom(12).hex()), 201, 202)
    path = f"/api/v1/investments/{investment['id']}"
    paid = False
    for _ in range(60):
        current = expect(api(token, "GET", path), 200)
        if current["status"] == "CONFIRMED":
            return
        if current.get("paymentUrl") and not paid:
            payment = current["paymentUrl"].rstrip("/").split("/")[-1]
            fetch(f"{PSP}/pay/{payment}/confirm", {"x": "1"})
            paid = True
        time.sleep(0.5)
    sys.exit(f"investment {investment['id']} is still {current['status']}")


def open_campaign(admin, investor, password, campaign):
    user, title, contract, target, price, terms, stages, target_return, raised = campaign
    business = next(b for b in BUSINESSES if b[0] == user)
    ensure_user(user, password, "issuer", "Demo", "Business")
    campaign_id = create(login(user, password), business, title, contract, target, price, terms, stages)["id"]
    rate(admin, campaign_id, business, target_return, terms.get("returnCapBp", 15_000))
    move(admin, campaign_id, "FUNDRAISING")
    invest(investor, campaign_id, raised)
    print("fundraising:", title, flush=True)


def main(demo_password, admin_password):
    connect(admin_password)
    foreign = [c for c in totp_credentials("issuer") if c.get("userLabel") != "scenario"]
    ensure_user("demo-admin", demo_password, "admin", "Demo", "Moderator")
    buyer = ensure_user("demo-investor", demo_password, "investor", "Demo", "Buyer")
    admin = login("demo-admin", demo_password)
    investors = [login("investor", demo_password), login("demo-investor", demo_password)]
    titles = {c["title"] for c in expect(api(admin, "GET", "/api/v1/campaigns?limit=100"), 200)["items"]}

    with ThreadPoolExecutor(max_workers=3) as pool:
        list(pool.map(lambda c: open_campaign(admin, investors[1], demo_password, c),
                      [c for c in CAMPAIGNS if c[1] not in titles]))

    own = [c for c in OWN_CAMPAIGNS if c[0] not in titles]
    if not own:
        return
    if foreign:
        print("issuer already has its own TOTP: campaigns of issuer are skipped")
        return
    issuer = login("issuer", demo_password)
    for title, terms, status, target, price in own:
        campaign = create(issuer, OWN_BUSINESS, title, "FORWARD", target, price, terms,
                          [("Закупівля матеріалів", 4_000), ("Виконання робіт", 6_000)])
        campaign_id = campaign["id"]
        if status != "DRAFT":
            rate(admin, campaign_id, OWN_BUSINESS, 2_400, 15_000)
            move(admin, campaign_id, "FUNDRAISING")
            for investor in investors:
                invest(investor, campaign_id, target // 4)
            move(admin, campaign_id, "ESCROW")
        if status == "ESCROW":
            expect(api(issuer, "PUT", f"/api/v1/campaigns/{campaign_id}/stages/{campaign['stages'][0]['id']}/submission"),
                   200)
            seed_ledger([{"id": user_id("investor")}, buyer], campaign_id, DEMO_CASH, 0)
        if status == "DISTRIBUTION":
            move(admin, campaign_id, "STAGES_IN_PROGRESS", "SALES", "DISTRIBUTION")
        print(status.lower() + ":", title)
    release_totp("issuer")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit("usage: demo_data.py <demo user password> <keycloak admin password>")
    main(sys.argv[1], sys.argv[2])
