#!/usr/bin/env python3
import base64
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

IMAGE = "sonarqube:26.12.0.136340-community"
NAME = "crowdinvest-sonarqube"
URL = "http://127.0.0.1:9009"
KEY = "crowdinvest"
PASSWORD = os.environ.get("SONAR_LOCAL_PASSWORD", "Local-Sonar-2027!")
METRICS = ("ncloc,coverage,line_coverage,duplicated_lines_density,bugs,vulnerabilities,code_smells,security_hotspots,"
           "security_hotspots_reviewed,reliability_rating,security_rating,sqale_rating,sqale_index,tests,"
           "cognitive_complexity,alert_status")


def call(path, data=None, password=PASSWORD):
    body = urllib.parse.urlencode(data).encode() if data is not None else None
    request = urllib.request.Request(URL + path, body)
    request.add_header("Authorization", "Basic " + base64.b64encode(f"admin:{password}".encode()).decode())
    with urllib.request.urlopen(request, timeout=20) as response:
        text = response.read()
    return json.loads(text) if text else {}


def start():
    if subprocess.run(["docker", "start", NAME], capture_output=True).returncode != 0:
        subprocess.run(["docker", "run", "-d", "--name", NAME, "-p", "127.0.0.1:9009:9000", "--memory", "3g", IMAGE],
                       check=True, capture_output=True)
    for _ in range(90):
        try:
            with urllib.request.urlopen(URL + "/api/system/status", timeout=5) as response:
                if json.load(response)["status"] == "UP":
                    return
        except (OSError, ValueError):
            pass
        time.sleep(2)
    sys.exit("SonarQube did not start")


def token():
    try:
        call("/api/users/change_password", {"login": "admin", "previousPassword": "admin", "password": PASSWORD}, "admin")
    except urllib.error.HTTPError:
        pass
    return call("/api/user_tokens/generate", {"name": f"local-{int(time.time())}"})["token"]


def issues():
    found, page = [], 1
    while True:
        batch = call(f"/api/issues/search?components={KEY}&resolved=false&ps=500&p={page}")
        found += batch["issues"]
        if page * 500 >= batch["paging"]["total"] or page == 20:
            return found
        page += 1


def export(out):
    os.makedirs(out, exist_ok=True)
    measures = call(f"/api/measures/component?component={KEY}&metricKeys={METRICS}")["component"]["measures"]
    gate = call(f"/api/qualitygates/project_status?projectKey={KEY}")["projectStatus"]
    hotspots = call(f"/api/hotspots/search?project={KEY}&ps=500")["hotspots"]
    fields = ("rule", "severity", "type", "component", "line", "message")
    data = {"image": IMAGE, "measures": {m["metric"]: m.get("value") for m in measures}, "qualityGate": gate,
            "issues": [{f: i.get(f) for f in fields} for i in issues()],
            "hotspots": [{f: h.get(f) for f in ("ruleKey", "vulnerabilityProbability", "status", "component", "line",
                                                 "message")} for h in hotspots]}
    with open(os.path.join(out, "sonarqube.json"), "w") as f:
        json.dump(data, f, ensure_ascii=False, indent=1)
    print(json.dumps(data["measures"]), gate["status"], len(data["issues"]), "issues", len(hotspots), "hotspots")


def main(out):
    start()
    env = dict(os.environ, SONAR_HOST_URL=URL, SONAR_TOKEN=token(), SONAR_PROJECT_KEY=KEY, SONAR_ORGANIZATION="")
    result = subprocess.run(["./gradlew", "sonar", "--console=plain", "-q", "-Dsonar.qualitygate.wait=false"], env=env)
    if result.returncode != 0:
        sys.exit(result.returncode)
    while call(f"/api/ce/component?component={KEY}").get("queue"):
        time.sleep(2)
    export(out)


if __name__ == "__main__":
    main(sys.argv[1])
