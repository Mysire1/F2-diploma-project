# Масштабування і мережеві політики в Kubernetes (M7.4, SRS-NFR-SCAL-01)

- Дата: 2026-12-26. Apple M4, 16 ГБ RAM, Docker Desktop 29.1.3 (VM 10 vCPU, 12 ГБ).
- minikube 1.39.0, Kubernetes 1.37.0, один вузол, 10 ГБ пам'яті, доповнення metrics-server і ingress-nginx. ROADMAP передбачав kind або minikube; використано minikube, бо кластер уже підготовлено у віхі M6.4.
- Чарт `deploy/helm/crowdinvest` з `values-minikube.yaml` і `values-hpa-demo.yaml`: 2–4 репліки, запит 250m CPU, ліміт 1 CPU, поріг 70 %.

## HPA

k6 1.8.3 у просторі імен `ingress-nginx`, `loadtest/hpa.js`: 400 запитів/с `GET /api/v1/campaigns` через API Gateway протягом 3 хв від 20 тестових інвесторів. `hpa.csv` — стан HPA кожні ~10 с: завантаження CPU у відсотках від запиту, бажана й поточна кількість реплік. Мета сценарію — показати реакцію HPA, а не виміряти затримку: генератор і всі поди ділять один вузол. Зменшення кількості реплік після навантаження не спостерігалося (вікно стабілізації HPA — 5 хв).

## NetworkPolicy

`networkpolicy.csv` — запит `/actuator/health/liveness` з пода одного сервісу до іншого, тайм-аут 4 с. Код 000 означає, що з'єднання не встановлено.

## Знахідка

За двох реплік кожного сервісу перший запуск чарту не вдався: друга репліка Ledger & Escrow Service отримувала від PostgreSQL помилку `remaining connection slots are reserved`, бо сума пулів з'єднань перевищила `max_connections = 100`. У чарті задано `infrastructure.postgresMaxConnections: 300`; після цього всі 22 поди стартували без перезапусків.
