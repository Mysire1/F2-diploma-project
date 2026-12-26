# Встановлення Helm-чарту в minikube (M6.4, SRS-NFR-INFRA-01, SRS-NFR-SCAL-01)

- Дата: 2026-12-25.
- Машина: Apple M4, 16 ГБ RAM, macOS 27.2, Docker Desktop 29.1.3.
- Кластер: minikube 1.39.0, профіль `crowdinvest`, драйвер docker, 6 vCPU, 6 ГБ RAM, Kubernetes 1.37.0, доповнення `ingress` (ingress-nginx) і `metrics-server`.
- Helm 3.22.1, kubectl 1.37.1.
- Чарт `deploy/helm/crowdinvest` з `values-minikube.yaml`: образи завантажено в кластер командою `minikube image load`, `minReplicas: 1` для HPA (для порівняння: за замовчуванням 2), запити ресурсів знижено до 100m CPU і 320 МіБ.

## Сценарій

Для кожного повтору: `helm uninstall`, видалення простору імен `crowdinvest` разом із томами, створення простору імен, `helm install`; далі щосекунди перевіряється, що всі 15 подів (9 сервісів, Web UI, PostgreSQL, Kafka, Redis, Keycloak, Mailpit) мають стан `Running` і `1/1 Ready`. Час рахується від запуску `helm install`.

Після встановлення виконано наскрізну перевірку через ingress-nginx (`kubectl port-forward`): вхід інвестора в Keycloak з PKCE за адресою `auth.crowdinvest.local`, видавець токена `http://auth.crowdinvest.local/realms/crowdinvest`, запити до Campaign і Portfolio Service через API Gateway (200), заявка з викликом Ledger сервісним токеном (422 — у інвестора немає коштів), `/internal/` (404), запит без токена (401).

## Обмеження

Дію NetworkPolicy в цьому експерименті не перевірено, лише створення об'єктів (16 політик); перевірку виконано пізніше (`experiments/2026-12-26-hpa/`). HPA показує завантаження CPU через metrics-server, але навантажувальне масштабування до 2 реплік не перевірялось.
