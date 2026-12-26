import json
import os
import subprocess
import sys

PROJECT = os.environ.get("COMPOSE_PROJECT_NAME", "crowdinvest")
REALM = "crowdinvest"
SCRIPT_TOTP_LABEL = "scenario"


def docker(*args, stdin=None):
    return subprocess.run(["docker", "exec", "-i", *args], input=stdin, capture_output=True, text=True, check=False)


def kcadm(*args):
    result = docker(f"{PROJECT}-keycloak-1", "/opt/keycloak/bin/kcadm.sh", *args)
    return result.returncode, result.stdout + result.stderr


def connect(admin_password):
    code, out = kcadm("config", "credentials", "--server", "http://localhost:8180", "--realm", "master",
                      "--user", "admin", "--password", admin_password)
    if code != 0:
        sys.exit("kcadm login failed: " + out)


def user_id(name):
    _, out = kcadm("get", "users", "-r", REALM, "-q", "username=" + name, "-q", "exact=true", "--fields", "id")
    return json.loads(out)[0]["id"]


def ensure_user(name, password, role, first_name, last_name):
    kcadm("create", "users", "-r", REALM, "-s", "username=" + name, "-s", "enabled=true",
          "-s", f"email={name}@crowdinvest.local", "-s", "emailVerified=true", "-s", "firstName=" + first_name,
          "-s", "lastName=" + last_name)
    kcadm("set-password", "-r", REALM, "--username", name, "--new-password", password)
    kcadm("add-roles", "-r", REALM, "--uusername", name, "--rolename", role)
    return {"username": name, "id": user_id(name)}


def totp_credentials(name):
    _, out = kcadm("get", f"users/{user_id(name)}/credentials", "-r", REALM)
    return [c for c in json.loads(out) if c["type"] == "otp"]


def release_totp(name):
    removed = 0
    for credential in totp_credentials(name):
        if credential.get("userLabel") == SCRIPT_TOTP_LABEL:
            code, out = kcadm("delete", f"users/{user_id(name)}/credentials/{credential['id']}", "-r", REALM)
            if code != 0:
                sys.exit(f"cannot remove the script TOTP of {name}: {out}")
            removed += 1
    return removed


if __name__ == "__main__":
    if len(sys.argv) < 3 or sys.argv[1] != "release-totp":
        sys.exit("usage: keycloak_admin.py release-totp <keycloak admin password> [user ...]")
    connect(sys.argv[2])
    for user in sys.argv[3:] or ["issuer", "verifier", "admin"]:
        print(user, "script TOTP removed:", release_totp(user))
