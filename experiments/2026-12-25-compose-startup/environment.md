# Запуск системи однією командою (M6.2, SRS-NFR-INFRA-01, SRS-NFR-PERF-06)

- Дата: 2026-12-25.
- Машина: Apple M4, 16 ГБ RAM, macOS 27.2.
- Docker Desktop: Engine 29.1.3, Compose v2.40.3; ресурси VM — 10 vCPU, 7,65 ГБ RAM.
- Gradle 9.7.1 (toolchain Java 21), Node.js 24.15.0, npm 11.12.1.
- Базові образи `eclipse-temurin:21-jre` і `nginxinc/nginx-unprivileged:1.31.7-alpine` (з фіксованим digest), образи інфраструктури вже були завантажені локально; кеш залежностей Gradle і npm теплий.

## Сценарії

1. `build_no_cache` — `docker compose build --no-cache` для 10 образів (9 сервісів і Web UI) з готових jar-файлів і `dist`.
2. `up_clean_volumes` — `docker compose down -v`, потім `docker compose up -d --wait --wait-timeout 300`: від команди до стану healthy усіх контейнерів із healthcheck (бази порожні, Flyway виконує міграції, Keycloak імпортує realm). Три повтори.
3. `boot_jars_rerun_tasks` — `./gradlew bootJar --rerun-tasks`; `web_ui_npm_ci_and_build` — `npm ci && npm run build`.
4. `make_up_*` — `make up` після `down -v`: збирання артефактів (up-to-date), образів і запуск; час кроків друкує `deploy/up.sh`.

`memory.csv` — `docker stats --no-stream` через 20 с після `make up` у стані спокою (без навантаження). Ліміти `cpus: 1`, `mem_limit: 768m` задано для 9 сервісів, `cpus: 0.5`, `mem_limit: 64m` — для Web UI.

## Обмеження

Вимірювання на одній машині з теплим кешем образів і залежностей; завантаження образів з реєстру на справді чистій машині не враховано. Перевірку PERF-01–PERF-04 під навантаженням у межах лімітів виконує віха M7.2.
