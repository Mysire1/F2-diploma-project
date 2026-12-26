# Перевірки ланцюжка постачання (M6.3, SRS-NFR-SEC-06)

- Дата: 2026-12-25; машина Apple M4, macOS 27.2, Docker Desktop 29.1.3.
- Gitleaks 8.30.1 (`zricethezav/gitleaks` з фіксованим digest): `gitleaks git /repo --redact`.
- OWASP Dependency-Check 13.1.0 (Gradle-плагін): `./gradlew dependencyCheckAggregate`, конфігурація `runtimeClasspath` усіх модулів, `skipTestGroups = false`, поріг `failBuildOnCVSS = 9.0`. Перше завантаження бази NVD без API-ключа тривало 25 хв 39 с; повторні запуски використовують локальну базу.
- Trivy 0.77.0 (`aquasec/trivy` з фіксованим digest): `trivy image --severity CRITICAL --ignore-unfixed` для образів, зібраних `docker compose build` після `./gradlew bootJar` і `npm run build`.

## Примітки

- Рядок `trivy-before-migration` — сканування образу Ledger & Escrow Service на Spring Boot 3.5.16 до переходу (ADR-004): 11 різних вразливостей рівня Critical у `tomcat-embed-core` 10.1.55, `spring-webmvc` 6.2.19 і `kafka-clients` 3.9.2.
- Перший запуск Dependency-Check проаналізував лише модулі без плагіна Spring Boot: `runtimeClasspath` сервісів успадковує конфігурацію `testAndDevelopmentOnly` і вважається плагіном тестовою. Після `skipTestGroups = false` аналізуються всі 13 модулів.
