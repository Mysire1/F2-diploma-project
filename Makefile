COMPOSE := docker compose --project-directory deploy -f deploy/docker-compose.yml

.PHONY: artifacts up down logs ps demo

deploy/.env:
	cp deploy/.env.example deploy/.env

artifacts:
	./gradlew bootJar --no-daemon
	cd src/web-ui && npm ci && npm run build

up: deploy/.env artifacts
	./deploy/up.sh

down:
	$(COMPOSE) down

logs:
	$(COMPOSE) logs -f --tail=100

ps:
	$(COMPOSE) ps

demo:
	@set -a; . deploy/.env; set +a; python3 tools/demo_data.py "$$DEMO_USER_PASSWORD" "$$KEYCLOAK_ADMIN_PASSWORD"
