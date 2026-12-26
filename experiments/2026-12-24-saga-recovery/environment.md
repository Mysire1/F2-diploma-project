# Середовище експерименту saga-recovery

| Параметр | Значення |
| --- | --- |
| CPU | Apple M4 |
| RAM | 16 ГіБ |
| ОС | macOS (Darwin 27.2, aarch64) |
| JDK сервісів | OpenJDK 21.0.9, `-Xmx384m`, окремий процес на сервіс |
| Kafka | apache/kafka:4.4.0 (Testcontainers, Docker Desktop) |
| PostgreSQL | postgres:16.16-alpine (Testcontainers, Docker Desktop) |
| Redis | redis:7.4.12-alpine (Testcontainers, Docker Desktop) |
| Docker | 29.1.3 |

Сценарій: `./gradlew :system-tests:test --rerun`, тести `InvestmentSagaSystemTest.ledgerKilled` і
`campaignKilled`, 5 запусків поспіль. Процес сервісу зупиняється `SIGKILL` під час Saga (інвестиція в
`PAYMENT_PENDING`), інвестор оплачує платіж, сервіс запускається знову. `convergence_ms` — час від
готовності перезапущеного сервісу (`/actuator/health/readiness` = 200) до стану інвестиції `CONFIRMED`,
який повертає `GET /api/v1/investments/{id}`; опитування кожні 200 мс.
Тайм-аут сеансу споживачів Kafka — 10 с. Усі сервіси й контейнери працюють на одному вузлі.
