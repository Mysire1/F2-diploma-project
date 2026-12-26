# Навантажувальні експерименти k6 (M7.2)

- Дата: 2026-12-25/26. Машина: Apple M4 (10 ядер), 16 ГБ RAM, macOS 27.2.
- Docker Desktop 29.1.3: VM 10 vCPU, 12 ГБ (збільшено з 7,65 ГБ, бо на 7,65 ГБ ядро вбивало контейнери Keycloak, Jaeger і Collector під навантаженням).
- Система: `deploy/docker-compose.yml`, усі 9 сервісів з лімітами `cpus: 1`, `mem_limit: 768m` (SRS-NFR-PERF-06); образи на `eclipse-temurin:21-jre`, Spring Boot 4.2.1; `JAVA_TOOL_OPTIONS`: `-XX:MaxRAMPercentage=70 -Djdk.virtualThreadScheduler.parallelism=8` (без `TieredStopAtLevel=1`); за лімітом 1 CPU JVM вибирає Serial GC.
- Генератор: `grafana/k6:1.8.3` у тій самій мережі Docker, запити до API Gateway (`http://api-gateway:8000`); 20 тестових інвесторів (`loadtest/seed.py`), токени через тимчасовий клієнт Keycloak `loadtest` (password grant), оновлення кожні 4 хв.
- Дані: 4 кампанії для PERF-01 (ціль по 100 млн грн), кампанія для PERF-02 (ціль 5 000 000 грн = 5000 інвестицій по 1000 грн), інструмент вторинного ринку з коштами 100 млн грн і 100 000 часток на кожного тестового інвестора.
- Перед кожним офіційним прогоном: `docker compose down -v`, запуск, засів, прогрів (90 с по 150 RPS і 60 с по 300 RPS), очікування порожніх черг outbox.

## Конфігурації

| Каталог | Опис |
| --- | --- |
| `full-telemetry` | Штатна конфігурація: експорт trace (100 %), логів і метрик в OpenTelemetry Collector |
| `metrics-only` | Експорт trace і логів вимкнено (`loadtest/metrics-only.override.yml`), метрики експортуються. Під час прогону override використовував `MANAGEMENT_TRACING_EXPORT_ENABLED=false`, що у Spring Boot вимикає й поширення контексту trace між сервісами; пізніше його замінено на `MANAGEMENT_TRACING_EXPORT_OTLP_ENABLED=false` |
| `g1` | Як `metrics-only`, але `-XX:+UseG1GC -XX:MaxGCPauseMillis=50`; варіант налаштування, від якого відмовились |
| `exploratory-1-collector-oom` | Пробний прогін: Collector і Jaeger були вбиті OOM через 3–4 хв, тому більшість часу trace не експортувались; до виправлення relay outbox |
| `exploratory-2-outbox-backlog` | Пробний прогін одразу після попереднього: relay розбирав чергу outbox (понад 200 тис. подій), що зайняло пул з'єднань Campaign Service |

Між пробними та офіційними прогонами внесено дві зміни коду й конфігурації: relay outbox публікує пакет подій, а потім чекає підтверджень Kafka; JVM отримала 8 carrier-потоків для віртуальних потоків (з одним carrier-потоком закріплений віртуальний потік зупиняв усі запити).

## Файли

- `*-summary.json` — підсумок k6 (`handleSummary`), `*-console.txt` — вивід k6.
- `*-prometheus.json` — ряди Prometheus за час прогону (`loadtest/export_prometheus.py`): p95 сервісів, інтенсивність, CPU, heap, черга outbox, відставання споживачів, очікування з'єднань Hikari.
- `*.png` — графіки (`loadtest/plot.py`).
- `metrics-only/spike-sql.csv` — SQL-звірка PERF-02: ціль кампанії і сума утримуваних інвестицій.
- `results.csv` — зведення всіх прогонів.
