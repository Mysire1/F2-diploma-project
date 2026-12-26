#!/usr/bin/env python3
import json
import os
import sys

PASSWORD = "loadtest-password-2027"
AUDIENCES = ["api-gateway", "campaign-service", "scoring-service", "portfolio-service"]


def main(directory):
    names = [f"lt-investor-{i:02d}" for i in range(1, 21)]
    users = [{"username": n, "enabled": True, "email": f"{n}@crowdinvest.local", "emailVerified": True,
              "firstName": "Load", "lastName": n, "realmRoles": ["investor"],
              "credentials": [{"type": "password", "value": PASSWORD, "temporary": False}]} for n in names]
    mappers = [{"name": "audience-" + a, "protocol": "openid-connect", "protocolMapper": "oidc-audience-mapper",
                "config": {"included.custom.audience": a, "access.token.claim": "true"}} for a in AUDIENCES]
    client = {"clientId": "loadtest", "enabled": True, "publicClient": True, "standardFlowEnabled": False,
              "directAccessGrantsEnabled": True, "fullScopeAllowed": True, "protocolMappers": mappers}
    with open(os.path.join(directory, "partial.json"), "w") as f:
        json.dump({"ifResourceExists": "SKIP", "users": users, "clients": [client]}, f)
    with open(os.path.join(directory, "seed.json"), "w") as f:
        json.dump({"password": PASSWORD, "users": names}, f)


if __name__ == "__main__":
    main(sys.argv[1])
