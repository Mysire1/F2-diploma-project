# Звіт верифікації вимог

Звіт зіставляє кожну вимогу [SRS](srs.md) з методом верифікації (T — тест, A — аналіз, I — інспекція, D — демонстрація), тестом або сценарієм, результатом і артефактом. Методи взято з таблиці верифікації SRS (§4); для вимог, яких там немає, метод визначено за змістом вимоги. Назви тестів містять ID вимоги в `@DisplayName`; усі тести проходять у `./gradlew build` (452 тести на гілці M6.5) і в CI. Результати експериментів — лише з прогонів, дані яких лежать у `experiments/`.

Статуси: **Виконано** — критерій приймання підтверджено; **Частково** — підтверджено частину критерію; **Не виконано** — критерій перевірено, і він не досягнутий; **Не реалізовано** — функцію не реалізовано, перевірки немає.

## Функціональні вимоги

| Вимога | Метод | Тест або сценарій | Результат | Статус |
| --- | --- | --- | --- | --- |
| SRS-FUN-01 | T | `CampaignApiIT.campaignLifecycle`, `CampaignPlanTest` | Кампанії обох типів створюються з умовами контракту й планом етапів; некоректні плани відхиляються з 422 | Виконано |
| SRS-FUN-02 | T | `CampaignDomainTest`, `CampaignServiceIT`, `CampaignApiIT` | Недопустимі переходи скінченного автомата повертають 409 | Виконано |
| SRS-FUN-03 | T | `CampaignServiceIT`, `CampaignApiIT` | Кожен перехід записується в `campaign_transitions` з ініціатором і часом; журнал лише доповнюється | Виконано |
| SRS-FUN-04 | T | `CampaignServiceIT` (паралельні інвестиції), k6 `spike-invest.js` | Сума інвестицій не перевищує ціль; у сценарії 10 000 запитів — 0 перепідписок | Виконано |
| SRS-FUN-05 | T | `InvestmentSagaIT`, `InvestmentSagaSystemTest`, `rel03.py` | Відмова платежу, дедлайн і скасування звільняють резерв і компенсують Saga | Виконано |
| SRS-FUN-06 | T | `ScoringModelTest`, `AssessmentTest`, `ScoringServiceIT` | Бальна модель рахує рейтинг з п'яти факторів, включно з воєнним ризиком регіону | Виконано |
| SRS-FUN-07 | T, A | `ReturnSimulationTest`, `AssessmentTest`, JMH | Результат відтворюваний за фіксованого seed; p95 моделювання 0,454 мс | Виконано |
| SRS-FUN-08 | T | `PortfolioDomainTest`, `PortfolioServiceIT` | Профіль ризику визначається за опитувальником з п'яти питань | Виконано |
| SRS-FUN-09 | T | `PortfolioDomainTest` (jqwik), `PortfolioServiceIT` | Пропозиція розподіляє суму між кампаніями відповідно до профілю; Σ часток = сума | Виконано |
| SRS-FUN-10 | T, A | `JournalEntryTest`, `LedgerReservationsIT`, SQL-інваріант після експериментів | Кожен рух — запис із проводками, що в сумі дають 0; база відхиляє незбалансований запис | Виконано |
| SRS-FUN-11 | T | `InvestmentSagaIT`, `TrancheReleaseIT` | Підтверджені кошти лежать на ескроу-рахунку кампанії до вивільнення траншу | Виконано |
| SRS-FUN-12 | T | `TrancheReleaseIT`, `TranchePolicyTest`, `CampaignServiceIT`, `CampaignApiIT` | Транш вивільняється лише після рішення призначеного верифікатора; дубль події не вивільняє вдруге | Виконано |
| SRS-FUN-13 | T | `TradeSettlementIT`, `TradeSettlementTest`, `SecondaryMarketSystemTest` | Угода розраховується однією транзакцією «поставка проти оплати»; часткових станів немає | Виконано |
| SRS-FUN-14 | T | `LedgerReservationsIT`, `EngineApiIT`, `OrderServiceLedgerTest` | Заявка без резерву не приймається (422); паралельні резервування не перевищують залишок | Виконано |
| SRS-FUN-15 | T | `MatchingEngineTest`, `OrderBookInvariantsTest` (jqwik) | Виконання відповідає Price-Time Priority для лімітних і ринкових заявок | Виконано |
| SRS-FUN-16 | T | `MatchingEngineTest`, `EngineApiIT`, `TradeSettlementIT` | Власник скасовує активну заявку, невикористаний резерв звільняється; чужа заявка — 404 | Виконано |
| SRS-FUN-17 | T | `DistributionServiceIT`, `TrancheReleaseIT` | Реєстр власників фіксується на кінець дати фіксації з урахуванням часток у резерві | Виконано |
| SRS-FUN-18 | T | `LargestRemainderDistributionTest` (jqwik), `DistributionServiceIT` | Σ виплат дорівнює сумі до розподілу; 100,00 грн → 33,34 + 33,33 + 33,33 | Виконано |
| SRS-FUN-19 | T | `NotificationIT`, `NotificationTemplatesTest`, `KeycloakRecipientDirectoryTest` | Листи про транш, угоду й виплату доставляються через SMTP не пізніше ніж за 60 с, один раз на подію | Виконано |
| SRS-FUN-20 | T | `KeycloakRealmIT`, `GatewayIT`, `SecurityMatrixIT` (6 сервісів) | Вхід OIDC з PKCE, чотири ролі, 401 без токена й 403 для недозволених ролей на всіх ендпоінтах | Виконано |

## Нефункціональні вимоги

| Вимога | Метод | Тест або сценарій | Результат | Статус |
| --- | --- | --- | --- | --- |
| SRS-NFR-PERF-01 | T | k6 `load-invest.js`, 500 RPS, 10 хв | Без експорту trace: p95 123,8 мс, p99 1285,5 мс, 5xx 0 %. З повною телеметрією: p95 2328,3 мс, p99 3642,2 мс | Частково |
| SRS-NFR-PERF-02 | T | k6 `spike-invest.js`, SQL-звірка | 10 000 запитів за 60 с: 5000 прийнято, 5000 відхилено з 422, 0 перепідписок, 5xx 0 % | Виконано |
| SRS-NFR-PERF-03 | T | JMH `MatchingEngineBenchmark` | 4,39 млн заявок/с; p99 0,584 мкс (фінальна версія коду) | Виконано |
| SRS-NFR-PERF-04 | T | k6 `load-orders.js`, 200 заявок/с, 5 хв | p95 583,8 мс; 6,6 % відповідей 503 | Не виконано |
| SRS-NFR-PERF-05 | T, A | JMH Монте-Карло | p95 0,454 мс на 10 000 сценаріїв (фінальна версія коду) | Виконано |
| SRS-NFR-PERF-06 | D | Docker Compose з лімітами | Сервіси працюють з `cpus: 1` і `mem_limit: 768m`; у цих лімітах PERF-02 виконано, PERF-01 — частково, PERF-04 — ні | Частково |
| SRS-NFR-SCAL-01 | D | Helm-чарт, minikube, k6 `hpa.js` | За CPU 193 % і 135 % від запиту HPA збільшив API Gateway і Campaign Service з 2 до 4 реплік | Виконано |
| SRS-NFR-SCAL-02 | T | `JournalRecoveryIT` | Книги розподіляються між розділами журналу за ключем інструмента | Виконано |
| SRS-NFR-REL-01 | T, A | `LedgerReservationsIT`, `InvestmentSagaIT`, `TradeSettlementIT`, SQL-інваріанти після k6 і експериментів надійності | Сума проводок = 0, баланси рахунків дорівнюють сумам проводок | Виконано |
| SRS-NFR-REL-02 | T | `InvestmentSagaIT`, `TradeSettlementIT`, `CampaignServiceIT`, `rel02.py` | 101 штучний дублікат (10 % записів чотирьох топіків) не змінив жодного лічильника | Виконано |
| SRS-NFR-REL-03 | T | `InvestmentSagaSystemTest`, `rel03.py` | Узгодження за 6,47–14,95 с після перезапуску Campaign, Ledger & Escrow, API Gateway, Notification | Виконано |
| SRS-NFR-REL-04 | T | `JournalRecoveryIT`, `rel04.py` | RTO 9,02–12,62 с у Docker Compose, усі активні заявки відновлено | Виконано |
| SRS-NFR-REL-05 | D | `rel05.sh` | Відновлення Ledger DB на момент часу з базової копії й WAL продемонстровано; щоденні копії й безперервне архівування WAL не налаштовано | Частково |
| SRS-NFR-REL-06 | T | `InvestmentSagaIT`, `OrderServiceLedgerTest`, `PortfolioServiceIT`, `StaleAssessmentIT`, `GatewayWebTest` | Тайм-аути 2 с, Circuit Breaker розмикається й повертає 503 з `Retry-After` | Виконано |
| SRS-NFR-REL-07 | T | `CampaignServiceIT`, `DistributionServiceIT`, `LedgerReservationsIT` | Повтор з тим самим `Idempotency-Key` повертає той самий результат і не змінює залишок | Виконано |
| SRS-NFR-DATA-01 | I, A | ArchUnit `MoneyRules` у всіх сервісах і ядрі, `MoneyTest` | Поля `*Minor` мають тип `long`; полів `double`, `float`, `BigDecimal` для грошей немає | Виконано |
| SRS-NFR-DATA-02 | T | `LedgerReservationsIT`, `CampaignServiceIT` | Роль застосунку не може змінювати чи видаляти проводки й журнал переходів | Виконано |
| SRS-NFR-SEC-01 | T | `KeycloakRealmIT`, `GatewayIT`, `SecurityMatrixIT` | RS256, 5 хв, перевірка за JWKS; токени з HS256, чужим видавцем, аудиторією чи простроченим строком відхиляються | Виконано |
| SRS-NFR-SEC-02 | T | `SecurityMatrixIT` у шести сервісах | Кожен ендпоінт повертає 403 для кожної недозволеної ролі | Виконано |
| SRS-NFR-SEC-03 | I | Ingress Helm-чарту | TLS налаштовано на Ingress; у Docker Compose і в навчальному кластері трафік іде через HTTP | Частково |
| SRS-NFR-SEC-04 | T | `GatewayIT`, k6 `ratelimit.js` | Перевищення 100 запитів/с → 429 з `Retry-After` (65,5 % відповідей при 300 запитів/с) | Виконано |
| SRS-NFR-SEC-05 | T | `CampaignApiIT`, `CampaignServiceIT`, `OrderControllerTest`, `GatewayIT`, `ProblemDetailsTest` | Некоректний DTO → 400 у форматі Problem Details без стеку викликів | Виконано |
| SRS-NFR-SEC-06 | A | `security.yml`: Gitleaks, Dependency-Check, Trivy | Секретів немає; 0 вразливостей із CVSS ≥ 9 у 239 залежностях; 0 Critical у 10 образах; конвеєр блокує злиття | Виконано |
| SRS-NFR-COMP-01 | — | — | Окремої схеми з шифрованими персональними даними немає: дані користувачів зберігаються лише в Keycloak, сервіси оперують ідентифікаторами | Не реалізовано |
| SRS-NFR-QUAL-01 | A | JaCoCo `jacocoTestCoverageVerification`, SonarQube | Покриття доменних пакетів від 97,6 %; Quality Gate локального SonarQube пройдено, але в Pull Request він не перевіряється без облікового запису SonarCloud | Частково |
| SRS-NFR-OBS-01 | D | `ObservabilityTest`, `GatewayIT`, `tools/uc01-trace.py` | UC-01 — один trace з 44 span-ів і 7 сервісів через HTTP, Kafka й outbox | Виконано |
| SRS-NFR-OBS-02 | T, D | `promtool test rules`, Alertmanager → Mailpit | Правила затримки й відставання спрацьовують на синтетичних рядах; тестове сповіщення доставлено | Виконано |
| SRS-NFR-INFRA-01 | D | `make up`, `helm install` у minikube | Запуск за 33–48 с; `helm install` без помилок, 15 подів готові за 32 с | Виконано |

## Підсумок

| Статус | Кількість вимог |
| --- | --- |
| Виконано | 41 |
| Частково | 5 |
| Не виконано | 1 |
| Не реалізовано | 1 |

Відхилення:

- **SRS-NFR-PERF-01 і SRS-NFR-PERF-04.** Сплески затримки інвестування збігаються з паузами Serial GC за ліміту 1 CPU; причини затримки заявок окремо не досліджувалися. Також не виконуються одночасно 100 % трасування і цільова затримка (підрозділ 3.12.2).
- **SRS-NFR-COMP-01.** Персональні дані поза Keycloak не зберігаються.
- **SRS-NFR-PERF-01, SRS-NFR-PERF-06, SRS-NFR-SEC-03, SRS-NFR-REL-05, SRS-NFR-QUAL-01.** Перевірено частково з причин, наведених у таблиці.

## Артефакти

| Каталог | Зміст |
| --- | --- |
| `experiments/2026-12-23-jmh-matching/`, `experiments/2026-12-23-jmh-montecarlo/` | JMH рушія й моделювання Монте-Карло |
| `experiments/2026-12-23-matching-recovery/` | Відновлення рушія зі знімка й журналу |
| `experiments/2026-12-24-saga-recovery/` | Перезапуск сервісів під час Saga (системні тести) |
| `experiments/2026-12-25-compose-startup/`, `experiments/2026-12-25-helm-minikube/` | Запуск у Docker Compose і Kubernetes |
| `experiments/2026-12-25-supply-chain-scan/` | Gitleaks, Dependency-Check, Trivy |
| `experiments/2026-12-25-observability/` | Наскрізний trace UC-01, доставка сповіщення |
| `experiments/2026-12-25-load/` | Навантажувальні експерименти k6 |
| `experiments/2026-12-26-reliability/` | Експерименти надійності |
| `experiments/2026-12-26-jmh-final-matching/`, `experiments/2026-12-26-jmh-final-montecarlo/` | JMH на фінальній версії коду |
| `experiments/2026-12-26-static-analysis/` | SonarQube, JaCoCo, Trivy, Dependency-Check |
| `experiments/2026-12-26-hpa/` | Масштабування HPA й дія NetworkPolicy |
