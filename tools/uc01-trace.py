#!/usr/bin/env python3
import urllib.request, urllib.parse, json, base64, re, hashlib, hmac, os, sys, time, struct, tempfile
from datetime import datetime, timedelta, timezone
KC = "http://localhost:8180/realms/crowdinvest/protocol/openid-connect"
GW = "http://localhost:8000"
REDIRECT = "http://localhost:5173/"
PW = sys.argv[1]
VERIFIER = "0195f0a0-0000-7000-8000-000000000003"

class NoRedir(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k): return None
op = urllib.request.build_opener(NoRedir)

def totp(secret):
    key = secret.encode()
    counter = struct.pack(">Q", int(time.time()) // 30)
    h = hmac.new(key, counter, hashlib.sha1).digest()
    o = h[-1] & 0x0F
    return "%06d" % ((struct.unpack(">I", h[o:o + 4])[0] & 0x7FFFFFFF) % 1000000)

def fetch(url, data=None, jar=None):
    headers = {}
    if jar: headers["Cookie"] = "; ".join(f"{k}={v}" for k, v in jar.items())
    req = urllib.request.Request(url, urllib.parse.urlencode(data).encode() if data else None, headers)
    try:
        r = op.open(req); status, hdrs, body = r.status, r.headers, r.read().decode()
    except urllib.error.HTTPError as e:
        status, hdrs, body = e.code, e.headers, e.read().decode(errors="ignore")
    for c in hdrs.get_all("Set-Cookie") or []:
        k, v = c.split(";", 1)[0].split("=", 1)
        if jar is not None: jar[k] = v
    return status, hdrs.get("Location"), body

def login(user):
    jar = {}
    ver = base64.urlsafe_b64encode(os.urandom(32)).rstrip(b"=").decode()
    ch = base64.urlsafe_b64encode(hashlib.sha256(ver.encode()).digest()).rstrip(b"=").decode()
    q = urllib.parse.urlencode({"client_id": "web-ui", "response_type": "code", "redirect_uri": REDIRECT, "scope": "openid",
                                "code_challenge": ch, "code_challenge_method": "S256", "state": "s"})
    _, _, html = fetch(KC + "/auth?" + q, jar=jar)
    action = re.search(r'id="kc-form-login"[^>]*action="([^"]+)"', html).group(1).replace("&amp;", "&")
    status, loc, body = fetch(action, {"username": user, "password": PW, "credentialId": ""}, jar)
    for _ in range(4):
        if loc and "code=" in loc: break
        if loc:
            status, loc2, body = fetch(loc, jar=jar); loc = loc2
            if loc: continue
        tag = re.search(r'<form[^>]*id="kc-(?:totp-settings-form|otp-login-form)"[^>]*>', body)
        form = re.search(r'action="([^"]+)"', tag.group(0)) if tag else None
        if not form:
            sys.exit("unexpected page for " + user)
        action = form.group(1).replace("&amp;", "&")
        secret = re.search(r'name="totpSecret"[^>]*value="([^"]+)"', body) or re.search(r'value="([^"]+)"[^>]*name="totpSecret"', body)
        if secret:
            hidden = secret.group(1)
            status, loc, body = fetch(action, {"totp": totp(hidden), "totpSecret": hidden, "userLabel": "uc01"}, jar)
        else:
            status, loc, body = fetch(action, {"otp": totp(open(os.path.join(tempfile.gettempdir(), "crowdinvest-totp-" + user)).read()), "login": "Sign In"}, jar)
        if secret:
            open(os.path.join(tempfile.gettempdir(), "crowdinvest-totp-" + user), "w").write(secret.group(1))
    code = urllib.parse.parse_qs(urllib.parse.urlparse(loc).query)["code"][0]
    _, _, tok = fetch(KC + "/token", {"grant_type": "authorization_code", "code": code, "redirect_uri": REDIRECT,
                                     "client_id": "web-ui", "code_verifier": ver})
    return json.loads(tok)["access_token"]

def api(token, method, path, body=None, key=None):
    h = {"Authorization": "Bearer " + token, "Content-Type": "application/json"}
    if key: h["Idempotency-Key"] = key
    req = urllib.request.Request(GW + path, json.dumps(body).encode() if body is not None else None, h, method=method)
    try:
        r = urllib.request.urlopen(req); return r.status, json.loads(r.read() or b"null"), r.headers
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode(errors="ignore")[:300], e.headers

issuer = login("issuer"); admin = login("admin"); investor = login("investor")
deadline = (datetime.now(timezone.utc) + timedelta(days=30)).strftime("%Y-%m-%dT%H:%M:%SZ")
st, campaign, _ = api(issuer, "POST", "/api/v1/campaigns", {
    "title": "Пшениця UC-01", "contractType": "FORWARD", "targetAmountMinor": 10000000, "sharePriceMinor": 100000,
    "fundingDeadline": deadline, "terms": {"productUnit": "kg", "productQuantityMilli": 5000000, "discountBp": 1500},
    "issuer": {"legalName": "ФГ Колос", "regionCode": "UA-73", "industryCode": "01.11", "foundedOn": "2019-04-01"},
    "stages": [{"title": "Посів", "trancheBp": 3000, "verifierId": VERIFIER}, {"title": "Збір", "trancheBp": 7000, "verifierId": VERIFIER}]})
print("create campaign", st)
cid = campaign["id"]
print("open", api(admin, "POST", f"/api/v1/campaigns/{cid}/transitions", {"targetStatus": "FUNDRAISING", "reason": "UC-01"})[0])
started = time.time()
st, inv, hdrs = api(investor, "POST", f"/api/v1/campaigns/{cid}/investments", {"amountMinor": 200000}, "uc01-key-" + os.urandom(6).hex())
print("invest", st, inv.get("status") if isinstance(inv, dict) else inv)
iid = inv["id"]
for _ in range(30):
    st, cur, _ = api(investor, "GET", f"/api/v1/investments/{iid}")
    if cur.get("paymentUrl"): break
    time.sleep(1)
print("payment pending", cur["status"], cur["paymentUrl"])
pid = cur["paymentUrl"].rstrip("/").split("/")[-1]
print("confirm", fetch(f"http://localhost:8090/pay/{pid}/confirm", {"x": "1"})[0])
for _ in range(30):
    st, cur, _ = api(investor, "GET", f"/api/v1/investments/{iid}")
    if cur["status"] in ("CONFIRMED", "FAILED", "CANCELLED"): break
    time.sleep(1)
print("final", cur["status"], "after", round(time.time() - started, 1), "s")
print(json.dumps({"campaignId": cid, "investmentId": iid, "status": cur["status"]}))
