import base64
import hashlib
import hmac
import json
import os
import re
import struct
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

KC = os.environ.get("KEYCLOAK_REALM", "http://localhost:8180/realms/crowdinvest") + "/protocol/openid-connect"
GW = os.environ.get("GATEWAY_URL", "http://localhost:8000")
REDIRECT = "http://localhost:5173/"


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


_opener = urllib.request.build_opener(_NoRedirect)


def totp(secret):
    counter = struct.pack(">Q", int(time.time()) // 30)
    digest = hmac.new(secret.encode(), counter, hashlib.sha1).digest()
    offset = digest[-1] & 0x0F
    return "%06d" % ((struct.unpack(">I", digest[offset:offset + 4])[0] & 0x7FFFFFFF) % 1000000)


def fetch(url, data=None, jar=None):
    headers = {}
    if jar:
        headers["Cookie"] = "; ".join(f"{k}={v}" for k, v in jar.items())
    request = urllib.request.Request(url, urllib.parse.urlencode(data).encode() if data else None, headers)
    try:
        response = _opener.open(request)
        status, response_headers, body = response.status, response.headers, response.read().decode()
    except urllib.error.HTTPError as e:
        status, response_headers, body = e.code, e.headers, e.read().decode(errors="ignore")
    for cookie in response_headers.get_all("Set-Cookie") or []:
        key, value = cookie.split(";", 1)[0].split("=", 1)
        if jar is not None:
            jar[key] = value
    return status, response_headers.get("Location"), body


def _secret_file(user):
    return os.path.join(tempfile.gettempdir(), "crowdinvest-totp-" + user)


def _fresh_code(user, secret):
    marker = _secret_file(user) + ".window"
    last = int(open(marker).read()) if os.path.exists(marker) else -1
    while int(time.time()) // 30 <= last:
        time.sleep(1)
    with open(marker, "w") as f:
        f.write(str(int(time.time()) // 30))
    return totp(secret)


def login(user, password):
    jar = {}
    verifier = base64.urlsafe_b64encode(os.urandom(32)).rstrip(b"=").decode()
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).rstrip(b"=").decode()
    query = urllib.parse.urlencode({"client_id": "web-ui", "response_type": "code", "redirect_uri": REDIRECT,
                                    "scope": "openid", "code_challenge": challenge,
                                    "code_challenge_method": "S256", "state": "s"})
    _, _, html = fetch(KC + "/auth?" + query, jar=jar)
    action = re.search(r'id="kc-form-login"[^>]*action="([^"]+)"', html).group(1).replace("&amp;", "&")
    _, location, body = fetch(action, {"username": user, "password": password, "credentialId": ""}, jar)
    for _ in range(4):
        if location and "code=" in location:
            break
        if location:
            _, location, body = fetch(location, jar=jar)
            if location:
                continue
        tag = re.search(r'<form[^>]*id="kc-(?:totp-settings-form|otp-login-form)"[^>]*>', body)
        if not tag:
            sys.exit("unexpected login page for " + user)
        action = re.search(r'action="([^"]+)"', tag.group(0)).group(1).replace("&amp;", "&")
        secret = (re.search(r'name="totpSecret"[^>]*value="([^"]+)"', body)
                  or re.search(r'value="([^"]+)"[^>]*name="totpSecret"', body))
        if secret:
            with open(_secret_file(user), "w") as f:
                f.write(secret.group(1))
            _, location, body = fetch(action, {"totp": _fresh_code(user, secret.group(1)), "totpSecret": secret.group(1),
                                               "userLabel": "scenario"}, jar)
        else:
            with open(_secret_file(user)) as f:
                stored = f.read()
            _, location, body = fetch(action, {"otp": _fresh_code(user, stored), "login": "Sign In"}, jar)
    code = urllib.parse.parse_qs(urllib.parse.urlparse(location).query)["code"][0]
    _, _, tokens = fetch(KC + "/token", {"grant_type": "authorization_code", "code": code, "redirect_uri": REDIRECT,
                                         "client_id": "web-ui", "code_verifier": verifier})
    return json.loads(tokens)["access_token"]


def api(token, method, path, body=None, key=None):
    headers = {"Authorization": "Bearer " + token, "Content-Type": "application/json"}
    if key:
        headers["Idempotency-Key"] = key
    request = urllib.request.Request(GW + path, json.dumps(body).encode() if body is not None else None, headers,
                                     method=method)
    try:
        response = urllib.request.urlopen(request)
        return response.status, json.loads(response.read() or b"null")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode(errors="ignore")[:300]
