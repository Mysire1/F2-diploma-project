# РОЗДІЛ 2. ОБҐРУНТУВАННЯ АРХІТЕКТУРНИХ РІШЕНЬ ТА ПРОЄКТУВАННЯ СИСТЕМИ

Архітектуру описано ієрархічною моделлю C4 [29] (рівні Context, Container, Component) за принципом Diagrams-as-Code. Кожен елемент архітектури трасується до вимог [специфікації SRS](srs.md) і до архітектурних рішень у каталозі [adr/](adr/).

## 2.1. Обґрунтування архітектурного стилю та патернів проєктування

### 2.1.1. Глобальний архітектурний стиль

Для системи обрано подієво-керовану мікросервісну архітектуру (Event-Driven Microservices) із синхронними викликами лише там, де відповідь потрібна до завершення запиту користувача. Межі сервісів проведено за бізнес-можливостями (Campaign, Scoring, Portfolio, Ledger & Escrow, Matching Engine, Distribution, Notification) і за правилом: кожен грошовий інваріант має перевірятися однією локальною ACID-транзакцією однієї бази даних. Інваріант «сума проводок операції дорівнює нулю» і розрахунок «поставка проти оплати» належать лише Ledger & Escrow Service ([SRS-FUN-10](srs.md#srs-fun-10), [SRS-FUN-13](srs.md#srs-fun-13)), а інваріант «сума інвестицій не перевищує цільову суму кампанії» — лише Campaign Service разом із Redis ([SRS-FUN-04](srs.md#srs-fun-04)). Міжсервісні транзакції через це не потрібні для збереження грошових інваріантів; між сервісами передаються лише факти, що вже відбулися.

Вибір обґрунтовано трьома вимогами, які модульний моноліт задовольняє гірше.

1. **Різні профілі навантаження.** Рушій зведення заявок обробляє ≥ 100 000 заявок/с на книгу з p99 ≤ 1 мс ([SRS-NFR-PERF-03](srs.md#srs-nfr-perf-03)) і утримує стан у пам'яті; моделювання Монте-Карло займає процесор до 2 с на кампанію ([SRS-NFR-PERF-05](srs.md#srs-nfr-perf-05)); ендпоінт інвестування вимагає p95 ≤ 200 мс при 500 RPS ([SRS-NFR-PERF-01](srs.md#srs-nfr-perf-01)). В одному процесі пауза збирача сміття або завантаження процесора моделюванням безпосередньо збільшує затримку рушія та інвестування. Окремі контейнери з лімітами 1 vCPU і 768 МіБ ([SRS-NFR-PERF-06](srs.md#srs-nfr-perf-06)) ізолюють ці профілі, а сервіси без локального стану масштабуються HPA за порогом CPU 70 % незалежно один від одного ([SRS-NFR-SCAL-01](srs.md#srs-nfr-scal-01)).
2. **Розподіл стану рушія.** Книги заявок розподіляються між екземплярами за ключем інструмента ([SRS-NFR-SCAL-02](srs.md#srs-nfr-scal-02)), що збігається з ключем розділу топіка `orders.commands` у Kafka. Масштабування рушія зводиться до збільшення кількості розділів і екземплярів, без зміни інших сервісів.
3. **Регуляторне відокремлення.** Автоматичне зведення заявок потребує ліцензії торгового майданчика (розділ 1), тому Matching Engine Service винесено в окремий контейнер, який можна вимкнути без зміни решти системи; первинне інвестування та ескроу при цьому працюють.

**Синхронні та асинхронні взаємодії.** Асинхронна взаємодія через Kafka є основною: події кампаній, кроки Saga, угоди, виплати, сповіщення ([ADR-001](adr/0001-choice-of-technology.md)). Синхронних міжсервісних викликів два, і обидва мають тайм-аут 2 с і Circuit Breaker ([SRS-NFR-REL-06](srs.md#srs-nfr-rel-06)): резервування коштів під заявку (Matching Engine → Ledger), бо заявку без резерву не можна приймати до книги ([SRS-FUN-14](srs.md#srs-fun-14)), і запит рейтингів (Portfolio → Scoring), бо пропозиція портфеля будується в межах запиту користувача. Ланцюжків синхронних викликів довжиною понад один перехід немає, тому збій одного сервісу не поширюється каскадно далі ніж на одного клієнта.

**Ціна рішення.** Узгодженість між сервісами — кінцева (eventual consistency): після оплати інвестиції статус у Campaign Service оновлюється подією, а не в тій самій транзакції. Вікно розбіжності обмежено вимогою [SRS-NFR-REL-03](srs.md#srs-nfr-rel-03): узгоджений стан не пізніше ніж за 30 с після відновлення сервісу; користувач до того бачить проміжний статус `PAYMENT_PENDING`. Друга ціна — експлуатаційна складність: 7 сервісів, 6 баз PostgreSQL, Kafka і Redis. Її компенсують запуск усієї системи однією командою Docker Compose ([SRS-NFR-INFRA-01](srs.md#srs-nfr-infra-01)) і наскрізне трасування 100 % запитів ([SRS-NFR-OBS-01](srs.md#srs-nfr-obs-01)). Третя ціна — вартість: мінімальна конфігурація прототипу в Kubernetes — 9 подів по 1 vCPU, тоді як модульний моноліт працював би на 2 подах; для прототипу прийнято розгортання в локальному кластері.

**Єдині точки відмови.** API Gateway і Keycloak є спільними вхідними точками, тому розгортаються щонайменше у 2 репліках. Kafka у локальному середовищі працює одним брокером; у цільовому розгортанні — 3 брокери з `replication.factor = 3` і `min.insync.replicas = 2`, що зберігає запис при відмові одного брокера. Недоступність Kafka не втрачає подій: вони залишаються в таблицях outbox до відновлення брокера. Redis не є джерелом істини: при втраті даних залишки кампаній відновлюються з Campaign DB ([2.7.4](#274-структура-ключів-redis)), а на час відновлення інвестування повертає 503.

Альтернативні стилі порівняно в таблиці 2.1.

Таблиця 2.1 – Порівняння архітектурних стилів

| Альтернатива | Масштабування рушія окремо | Ізоляція навантаження Монте-Карло | Вимкнення рушія без зміни інших модулів | Транзакції між модулями | Експлуатаційна складність |
| --- | --- | --- | --- | --- | --- |
| Модульний моноліт | Ні (масштабується весь процес) | Ні (спільний пул потоків і купа JVM) | Частково (прапорець конфігурації) | Локальні ACID | Низька |
| Мікросервіси із синхронним REST | Так | Так | Так | Відсутні; ланцюжки викликів | Висока, каскадні збої |
| Подієво-керовані мікросервіси (обрано) | Так | Так | Так | Відсутні; Saga і Outbox | Висока, компенсується Compose і трасуванням |

### 2.1.2. Патерни мікрорівня

Застосовані патерни наведено в таблиці 2.2.

Таблиця 2.2 – Патерни мікрорівня

| Патерн | Де застосовано | Яку проблему вирішує |
| --- | --- | --- |
| Hexagonal Architecture (Ports and Adapters) + Dependency Injection | Ledger & Escrow Service, Campaign Service | Бізнес-логіка залежить від інтерфейсів `LedgerRepository`, `EventPublisher`, `PaymentGateway`, а не від JPA, Kafka чи HTTP-клієнта. Заміна платіжного провайдера змінює один адаптер; доменне ядро тестується без Spring і контейнерів ([2.3](#23-компонентне-моделювання-та-опис-серверного-ядра)) |
| Repository + Unit of Work | Ledger & Escrow Service | Проводки, оновлення залишку рахунку і запис outbox зберігаються однією транзакцією JPA; часткове збереження операції неможливе |
| Saga (оркестрація) [12] | `InvestmentSagaOrchestrator` | Інвестування охоплює Campaign Service, Ledger і платіжного провайдера, між якими немає спільної транзакції. Оркестрацію обрано замість хореографії, бо кроки й компенсації описані в одному класі, а стан зберігається в `saga_instances` і переживає перезапуск ([2.6](#26-моделювання-користувацького-досвіду-та-транзакційних-сценаріїв)) |
| Transactional Outbox [13] | Усі сервіси, що публікують події | Усуває проблему подвійного запису: подія фіксується в тій самій транзакції, що й зміна стану, і публікується окремим процесом `OutboxRelay` |
| Idempotent Consumer + Idempotency Key | Споживачі Kafka, грошові REST-ендпоінти | Kafka гарантує доставку «щонайменше один раз»; таблиці `processed_messages` і `idempotency_keys` роблять повторну доставку безпечною ([SRS-NFR-REL-02](srs.md#srs-nfr-rel-02), [SRS-NFR-REL-07](srs.md#srs-nfr-rel-07)) |
| Timeout + Circuit Breaker + Retry з експоненційною затримкою | Клієнти Matching → Ledger, Portfolio → Scoring, Ledger → платіжний провайдер | Без тайм-ауту повільний Ledger утримує потоки Matching Engine Service, і черга запитів зростає до вичерпання пулу. Тайм-аут 2 с обмежує час утримання потоку; Circuit Breaker після ≥ 50 % помилок у вікні з 20 викликів одразу повертає 503 замість нових спроб, що знімає навантаження із сервісу, який відновлюється |
| Single Writer | Книга заявок у Matching Engine Service | Кожну книгу змінює один потік, тому черги заявок не потребують блокувань; мережевий виклик резервування виконується до запису команди в журнал і не блокує потік книги |
| Strategy | Фактори скорингу в Scoring Service | Кожен фактор ризику (зокрема воєнний ризик регіону) реалізує спільний інтерфейс; новий фактор додається без зміни бальної моделі |

**Свідомо не застосовано.** CQRS з окремими моделями читання не застосовано: операцій читання з високим навантаженням, для яких реляційних індексів недостатньо, у вимогах немає, а окрема модель читання додала б ще одну кінцеву узгодженість. Event Sourcing застосовано лише в рушії зведення заявок (журнал команд `orders.commands` і знімки), де він потрібен для відновлення стану ([SRS-NFR-REL-04](srs.md#srs-nfr-rel-04)); для решти сервісів достатньо журналу переходів і проводок.

### 2.1.3. Реєстр архітектурних рішень

Архітектурні рішення наведено в таблиці 2.3.

Таблиця 2.3 – Реєстр архітектурних рішень

| ADR | Рішення | Статус | Пов'язані вимоги |
| --- | --- | --- | --- |
| [ADR-001](adr/0001-choice-of-technology.md) | Apache Kafka як брокер доменних подій і журнал команд рушія | Approved | [SRS-NFR-SCAL-02](srs.md#srs-nfr-scal-02), [SRS-NFR-REL-02](srs.md#srs-nfr-rel-02), [SRS-NFR-REL-04](srs.md#srs-nfr-rel-04) |
| [ADR-002](adr/0002-matching-journal-exactly-once.md) | Транзакції Kafka (exactly-once) для журналу команд рушія, топік подій `matching.events`, знімки на рівні розділу | Approved | [SRS-NFR-REL-02](srs.md#srs-nfr-rel-02), [SRS-NFR-REL-04](srs.md#srs-nfr-rel-04), [SRS-NFR-SCAL-02](srs.md#srs-nfr-scal-02) |
| [ADR-003](adr/0003-reservation-release-from-event-stream.md) | Звільнення залишку резерву Ledger за подіями рушія в порядку журналу; `buyPriceMinor` у `TradeExecuted` | Proposed | [SRS-FUN-13](srs.md#srs-fun-13), [SRS-FUN-14](srs.md#srs-fun-14), [SRS-FUN-16](srs.md#srs-fun-16) |
| [ADR-004](adr/0004-spring-boot-4-migration.md) | Перехід на Spring Boot 4.2, Spring Cloud 2026.0 і Kafka 4 для проходження блокуючих перевірок вразливостей | Proposed | [SRS-NFR-SEC-06](srs.md#srs-nfr-sec-06), [SRS-NFR-QUAL-01](srs.md#srs-nfr-qual-01) |

## 2.2. Контекстне та контейнерне моделювання системи (C4 Model)

<a name="c4-level-1"></a>

### 2.2.1. Рівень 1. System Context

Систему, її користувачів і зовнішні системи показано на рисунку 2.1.

```mermaid
flowchart TB
  investor["<b>Інвестор</b><br/>[Person]<br/>Інвестує, торгує частками,<br/>отримує виплати"]:::person
  issuer["<b>Бізнес-емітент</b><br/>[Person]<br/>Залучає фінансування,<br/>звітує про етапи"]:::person
  verifier["<b>Верифікатор</b><br/>[Person]<br/>Підтверджує етапи робіт"]:::person
  admin["<b>Адміністратор</b><br/>[Person]<br/>Модерує кампанії, аудит"]:::person

  platform["<b>Платформа краудінвестингу</b><br/>[Software System]<br/>Кампанії, скоринг, ескроу, облік коштів,<br/>вторинний ринок, розподіл прибутку"]:::system

  psp["<b>Платіжний провайдер</b><br/>[External System]<br/>Поповнення, виплати, повернення"]:::ext
  smtp["<b>Поштовий сервер</b><br/>[External System]<br/>Доставка сповіщень"]:::ext
  riskdata["<b>Джерела даних про ризики</b><br/>[External System]<br/>Погода, небезпечні території"]:::ext

  investor -- "Інвестує, подає заявки<br/>[REST / HTTPS, WSS]" --> platform
  issuer -- "Створює кампанії, звіти<br/>[REST / HTTPS]" --> platform
  verifier -- "Підтверджує етапи<br/>[REST / HTTPS]" --> platform
  admin -- "Модерує, аудит<br/>[REST / HTTPS]" --> platform
  platform <-- "Платежі, виплати; вебхуки статусу<br/>[REST / HTTPS]" --> psp
  platform -- "Сповіщення<br/>[SMTP / TLS]" --> smtp
  platform -- "Дані для скорингу<br/>[REST / HTTPS]" --> riskdata

  classDef person fill:#08427b,stroke:#052e56,color:#fff
  classDef system fill:#1168bd,stroke:#0b4884,color:#fff
  classDef container fill:#1168bd,stroke:#0b4884,color:#fff
  classDef component fill:#85bbf0,stroke:#5d82a8,color:#000
  classDef db fill:#438dd5,stroke:#2e6295,color:#fff
  classDef ext fill:#999999,stroke:#6b6b6b,color:#fff
```

Рисунок 2.1 – Діаграма контексту системи (C4, рівень 1)

**Опис елементів і зв'язків.**

- **Платформа краудінвестингу** — система, що розробляється; її межі визначено в [SRS, розділ 1](srs.md#1-system-context-контекст-системи).
- **Інвестор** взаємодіє з платформою через REST / HTTPS (інвестування, заявки — [SRS-FUN-04](srs.md#srs-fun-04), [SRS-FUN-14](srs.md#srs-fun-14)) і отримує ринкові дані через WebSocket / WSS.
- **Бізнес-емітент** створює кампанії та звітує про етапи через REST / HTTPS ([SRS-FUN-01](srs.md#srs-fun-01)).
- **Верифікатор** підтверджує етапи робіт через REST / HTTPS ([SRS-FUN-12](srs.md#srs-fun-12)).
- **Адміністратор** модерує кампанії та переглядає аудиторський журнал через REST / HTTPS ([SRS-FUN-03](srs.md#srs-fun-03)).
- **Платіжний провайдер** (зовнішня система) приймає платіжні запити через REST / HTTPS і повідомляє статус платежу вебхуком REST / HTTPS ([SRS-FUN-05](srs.md#srs-fun-05)).
- **Поштовий сервер** (зовнішня система) доставляє сповіщення за SMTP / TLS ([SRS-FUN-19](srs.md#srs-fun-19)).
- **Джерела відкритих даних про ризики** (зовнішні системи) надають погодні дані та дані про потенційно небезпечні території через REST / HTTPS ([SRS-FUN-06](srs.md#srs-fun-06)).

<a name="c4-level-2"></a>

### 2.2.2. Рівень 2. Container Diagram

Контейнери системи та зв'язки між ними показано на рисунку 2.2.

```mermaid
flowchart TB
  user["<b>Користувач</b><br/>[Person]<br/>Інвестор, емітент, верифікатор, адміністратор"]:::person

  subgraph platform["Платформа краудінвестингу [Software System]"]
    direction TB
    spa["<b>Web UI</b><br/>[Container: React, TypeScript]<br/>Застосунок для всіх ролей"]:::container
    idp["<b>Identity Provider</b><br/>[Container: Keycloak]<br/>OIDC, видача JWT, ролі"]:::container
    gateway["<b>API Gateway</b><br/>[Container: Spring Cloud Gateway]<br/>Маршрутизація, JWT, Rate Limiting"]:::container

    campaign["<b>Campaign Service</b><br/>[Container: Java 21, Spring Boot]<br/>Кампанії, контракти, резервування"]:::container
    scoring["<b>Scoring Service</b><br/>[Container: Java 21, Spring Boot]<br/>Бальна модель, Монте-Карло"]:::container
    portfolio["<b>Portfolio Service</b><br/>[Container: Java 21, Spring Boot]<br/>Профіль ризику, розподіл суми"]:::container
    ledger["<b>Ledger & Escrow Service</b><br/>[Container: Java 21, Spring Boot]<br/>Подвійний запис, ескроу, Saga, DvP"]:::container
    matching["<b>Matching Engine Service</b><br/>[Container: Java 21]<br/>Книга заявок, Price-Time Priority"]:::container
    distribution["<b>Distribution Service</b><br/>[Container: Java 21, Spring Boot]<br/>Реєстр власників, виплати"]:::container
    notification["<b>Notification Service</b><br/>[Container: Java 21, Spring Boot]<br/>Сповіщення користувачів"]:::container

    kafka[["<b>Event Bus</b><br/>[Container: Apache Kafka]<br/>Доменні події, журнал команд рушія"]]:::queue
    redis[("<b>Reservation Store</b><br/>[Redis]<br/>Лічильники залишку")]:::db
    campaignDb[("<b>Campaign DB</b><br/>[PostgreSQL]")]:::db
    scoringDb[("<b>Scoring DB</b><br/>[PostgreSQL]")]:::db
    portfolioDb[("<b>Portfolio DB</b><br/>[PostgreSQL]")]:::db
    ledgerDb[("<b>Ledger DB</b><br/>[PostgreSQL]")]:::db
    matchingDb[("<b>Matching Snapshot DB</b><br/>[PostgreSQL]")]:::db
    distributionDb[("<b>Distribution DB</b><br/>[PostgreSQL]")]:::db
    otel["<b>Observability Stack</b><br/>[Container: OpenTelemetry, Prometheus,<br/>Grafana, Jaeger, Loki]"]:::container
  end

  psp["<b>Платіжний провайдер</b><br/>[External System]"]:::ext
  riskdata["<b>Джерела даних про ризики</b><br/>[External System]"]:::ext
  smtp["<b>Поштовий сервер</b><br/>[External System]"]:::ext

  user -- "Використовує<br/>[HTTPS]" --> spa
  spa -- "Автентифікація<br/>[OIDC / HTTPS]" --> idp
  spa -- "API з JWT, ринкові дані<br/>[REST / HTTPS, WSS]" --> gateway
  gateway -- "Ключі підпису<br/>[JWKS / HTTPS]" --> idp

  gateway -- "[REST / HTTP]" --> campaign
  gateway -- "[REST / HTTP]" --> scoring
  gateway -- "[REST / HTTP]" --> portfolio
  gateway -- "[REST / HTTP]" --> ledger
  gateway -- "Заявки, ринкові дані<br/>[REST / HTTP, WebSocket]" --> matching
  gateway -- "[REST / HTTP]" --> distribution

  portfolio -- "Рейтинги кампаній<br/>[REST / HTTP]" --> scoring
  matching -- "Резервування<br/>[REST / HTTP]" --> ledger

  campaign -- "Атомарне резервування<br/>[RESP / TCP]" --> redis
  campaign -- "[SQL / JDBC]" --> campaignDb
  scoring -- "[SQL / JDBC]" --> scoringDb
  portfolio -- "[SQL / JDBC]" --> portfolioDb
  ledger -- "Проводки<br/>[SQL / JDBC]" --> ledgerDb
  matching -- "Знімки книг<br/>[SQL / JDBC]" --> matchingDb
  distribution -- "[SQL / JDBC]" --> distributionDb

  campaign -- "Події кампаній<br/>[Kafka / TCP]" --> kafka
  ledger <-- "Події Saga<br/>[Kafka / TCP]" --> kafka
  matching -- "Журнал команд, угоди<br/>[Kafka / TCP]" --> kafka
  kafka -- "Події продажу<br/>[Kafka / TCP]" --> distribution
  kafka -- "Доменні події<br/>[Kafka / TCP]" --> notification

  scoring -- "Дані ризиків<br/>[REST / HTTPS]" --> riskdata
  ledger -- "Платежі, виплати<br/>[REST / HTTPS]" --> psp
  psp -. "Вебхуки<br/>[REST / HTTPS]" .-> gateway
  notification -- "Листи<br/>[SMTP / TLS]" --> smtp
  ledger -. "Телеметрія всіх сервісів<br/>[OTLP / gRPC]" .-> otel

  classDef person fill:#08427b,stroke:#052e56,color:#fff
  classDef container fill:#1168bd,stroke:#0b4884,color:#fff
  classDef db fill:#438dd5,stroke:#2e6295,color:#fff
  classDef queue fill:#438dd5,stroke:#2e6295,color:#fff
  classDef ext fill:#999999,stroke:#6b6b6b,color:#fff
  style platform fill:none,stroke:#444,stroke-dasharray:5 5
```

Рисунок 2.2 – Діаграма контейнерів (C4, рівень 2)

**Опис контейнерів.**

Контейнери описано в таблиці 2.4.

Таблиця 2.4 – Контейнери системи

| Контейнер | Технологія | Відповідальність | Вимоги |
| --- | --- | --- | --- |
| Web UI | React, TypeScript | Інтерфейс усіх ролей, ринкові дані через WebSocket | [SRS-FUN-20](srs.md#srs-fun-20) |
| API Gateway | Spring Cloud Gateway | Єдина точка входу, перевірка JWT, Rate Limiting, маршрутизація | [SRS-NFR-SEC-01](srs.md#srs-nfr-sec-01), [SRS-NFR-SEC-04](srs.md#srs-nfr-sec-04) |
| Identity Provider | Keycloak | OIDC, видача JWT (RS256), керування ролями | [SRS-FUN-20](srs.md#srs-fun-20), [SRS-NFR-SEC-02](srs.md#srs-nfr-sec-02) |
| Campaign Service | Java 21, Spring Boot | Кампанії, контракти, скінченний автомат, аудит, резервування залишку | [SRS-FUN-01](srs.md#srs-fun-01)–[SRS-FUN-05](srs.md#srs-fun-05) |
| Scoring Service | Java 21, Spring Boot | Бальна модель, моделювання Монте-Карло | [SRS-FUN-06](srs.md#srs-fun-06), [SRS-FUN-07](srs.md#srs-fun-07), [SRS-NFR-PERF-05](srs.md#srs-nfr-perf-05) |
| Portfolio Service | Java 21, Spring Boot | Профіль ризику, розподіл суми | [SRS-FUN-08](srs.md#srs-fun-08), [SRS-FUN-09](srs.md#srs-fun-09) |
| Ledger & Escrow Service | Java 21, Spring Boot | Подвійний запис, ескроу, транші, оркестрація Saga, DvP | [SRS-FUN-10](srs.md#srs-fun-10)–[SRS-FUN-13](srs.md#srs-fun-13), [SRS-NFR-REL-01](srs.md#srs-nfr-rel-01) |
| Matching Engine Service | Java 21 | Книги заявок у пам'яті, Price-Time Priority, знімки стану | [SRS-FUN-14](srs.md#srs-fun-14)–[SRS-FUN-16](srs.md#srs-fun-16), [SRS-NFR-PERF-03](srs.md#srs-nfr-perf-03), [SRS-NFR-REL-04](srs.md#srs-nfr-rel-04) |
| Distribution Service | Java 21, Spring Boot | Реєстр власників, розподіл прибутку | [SRS-FUN-17](srs.md#srs-fun-17), [SRS-FUN-18](srs.md#srs-fun-18) |
| Notification Service | Java 21, Spring Boot | Сповіщення за доменними подіями | [SRS-FUN-19](srs.md#srs-fun-19) |
| Event Bus | Apache Kafka | Доменні події, журнал команд рушія | [ADR-001](adr/0001-choice-of-technology.md), [SRS-NFR-REL-02](srs.md#srs-nfr-rel-02) |
| Reservation Store | Redis | Атомарні лічильники залишку кампаній | [SRS-FUN-04](srs.md#srs-fun-04), [SRS-NFR-PERF-02](srs.md#srs-nfr-perf-02) |
| Campaign DB, Scoring DB, Portfolio DB, Ledger DB, Distribution DB | PostgreSQL | Окрема база на сервіс (Database per Service) | [SRS-NFR-DATA-01](srs.md#srs-nfr-data-01), [SRS-NFR-REL-05](srs.md#srs-nfr-rel-05) |
| Matching Snapshot DB | PostgreSQL | Знімки книг заявок з offset журналу команд | [SRS-NFR-REL-04](srs.md#srs-nfr-rel-04) |
| Observability Stack | OpenTelemetry Collector, Prometheus, Grafana, Jaeger, Loki | Трейси, метрики, логи, алерти | [SRS-NFR-OBS-01](srs.md#srs-nfr-obs-01), [SRS-NFR-OBS-02](srs.md#srs-nfr-obs-02) |

**Протоколи взаємодії.**

- Web UI → API Gateway: REST / HTTPS для операцій, WebSocket / WSS для потоку ринкових даних; TLS 1.2+ ([SRS-NFR-SEC-03](srs.md#srs-nfr-sec-03)).
- Web UI → Identity Provider: OIDC Authorization Code Flow із PKCE через HTTPS.
- API Gateway → Identity Provider: отримання ключів JWKS через HTTPS для перевірки підпису JWT.
- API Gateway → сервіси: REST / HTTP усередині кластера; Matching Engine Service додатково приймає WebSocket.
- Сервіси ↔ Event Bus: Kafka protocol / TCP; публікація виконується через Transactional Outbox, споживання — через Idempotent Consumer ([ADR-001](adr/0001-choice-of-technology.md)).
- Matching Engine Service → Ledger & Escrow Service: синхронне резервування коштів і часток через REST / HTTP з тайм-аутом 2 с і Circuit Breaker ([SRS-FUN-14](srs.md#srs-fun-14), [SRS-NFR-REL-06](srs.md#srs-nfr-rel-06)).
- Campaign Service → Redis: RESP / TCP, атомарне зменшення залишку скриптом Lua ([SRS-FUN-04](srs.md#srs-fun-04)).
- Сервіси → PostgreSQL: SQL / JDBC.
- Ledger & Escrow Service → Платіжний провайдер: REST / HTTPS; зворотні вебхуки надходять через API Gateway.
- Notification Service → Поштовий сервер: SMTP / TLS.
- Усі сервіси → Observability Stack: OTLP / gRPC (на діаграмі показано один зв'язок для читабельності).

<a name="c4-level-3"></a>

## 2.3. Компонентне моделювання та опис серверного ядра

Для декомпозиції обрано **Ledger & Escrow Service**: він є єдиним джерелом істини про грошові залишки, оркеструє Saga інвестування, виконує розрахунок DvP і обробляє події від трьох інших сервісів. Помилка в ньому безпосередньо порушує інваріант [SRS-NFR-REL-01](srs.md#srs-nfr-rel-01).

Компоненти сервісу показано на рисунку 2.3.

```mermaid
flowchart TB
  gateway["<b>API Gateway</b><br/>[Container: Spring Cloud Gateway]"]:::container
  idp["<b>Identity Provider</b><br/>[Container: Keycloak]"]:::container
  kafkaIn[["<b>Event Bus</b><br/>[Container: Apache Kafka]"]]:::db

  subgraph svc["Ledger & Escrow Service [Container: Java 21, Spring Boot]"]
    direction TB
    subgraph web["Вхідний шар"]
      jwt["<b>JwtAuthenticationFilter</b><br/>[Spring Security OAuth2]"]:::component
      rbac["<b>AuthorizationGuard</b><br/>[@PreAuthorize, RBAC]"]:::component
      ctrl["<b>LedgerController, EscrowController</b><br/>[Spring MVC REST]"]:::component
      valid["<b>RequestValidator</b><br/>[Bean Validation]"]:::component
      errors["<b>GlobalExceptionHandler</b><br/>[Problem Details]"]:::component
      consumer["<b>DomainEventConsumer</b><br/>[Spring for Apache Kafka]"]:::component
      idem["<b>IdempotencyGuard</b><br/>[Spring Component]"]:::component
    end
    subgraph app["Прикладний шар"]
      saga["<b>InvestmentSagaOrchestrator</b><br/>[Application Service]"]:::component
      escrow["<b>EscrowService</b><br/>[Application Service]"]:::component
      settle["<b>SettlementService</b><br/>[Application Service, DvP]"]:::component
    end
    subgraph core["Домен і порти"]
      domain["<b>LedgerDomain</b><br/>[Domain Model]<br/>Σ проводок = 0"]:::component
      repoPort["<b>LedgerRepository</b><br/>[Port, interface]"]:::component
      outboxPort["<b>EventPublisher</b><br/>[Port, interface]"]:::component
      payPort["<b>PaymentGateway</b><br/>[Port, interface]"]:::component
    end
    subgraph infra["Адаптери"]
      jpa["<b>JpaLedgerAdapter</b><br/>[Spring Data JPA]"]:::component
      outbox["<b>OutboxAdapter, OutboxRelay</b><br/>[JPA, KafkaTemplate]"]:::component
      psclient["<b>PaymentProviderClient</b><br/>[RestClient, Resilience4j]"]:::component
      telemetry["<b>TelemetryInstrumentation</b><br/>[Micrometer, OpenTelemetry]"]:::component
    end
  end

  ledgerDb[("<b>Ledger DB</b><br/>[PostgreSQL]")]:::db
  kafkaOut[["<b>Event Bus</b><br/>[Container: Apache Kafka]"]]:::db
  psp["<b>Платіжний провайдер</b><br/>[External System]"]:::ext
  otel["<b>Observability Stack</b><br/>[Container: OTel Collector]"]:::container

  gateway -- "Bearer JWT [REST / HTTP]" --> jwt
  jwt -- "JWKS [HTTPS]" --> idp
  jwt --> rbac --> ctrl
  ctrl --> valid
  ctrl --> errors
  kafkaIn -- "Події [Kafka / TCP]" --> consumer
  ctrl -- "Idempotency-Key" --> idem
  consumer -- "messageId" --> idem
  idem --> saga & escrow & settle
  saga & escrow & settle --> domain
  saga & escrow & settle --> repoPort
  saga & settle --> outboxPort
  saga --> payPort
  repoPort -. "implements" .- jpa
  outboxPort -. "implements" .- outbox
  payPort -. "implements" .- psclient
  jpa -- "[SQL / JDBC]" --> ledgerDb
  outbox -- "[SQL / JDBC]" --> ledgerDb
  outbox -- "[Kafka / TCP]" --> kafkaOut
  psclient -- "[REST / HTTPS]" --> psp
  telemetry -- "[OTLP / gRPC]" --> otel
  classDef person fill:#08427b,stroke:#052e56,color:#fff
  classDef system fill:#1168bd,stroke:#0b4884,color:#fff
  classDef container fill:#1168bd,stroke:#0b4884,color:#fff
  classDef component fill:#85bbf0,stroke:#5d82a8,color:#000
  classDef db fill:#438dd5,stroke:#2e6295,color:#fff
  classDef ext fill:#999999,stroke:#6b6b6b,color:#fff
  style svc fill:none,stroke:#444,stroke-dasharray:5 5
  style web fill:#f4f8fc,stroke:#bbb
  style app fill:#f4f8fc,stroke:#bbb
  style core fill:#f4f8fc,stroke:#bbb
  style infra fill:#f4f8fc,stroke:#bbb
```

Рисунок 2.3 – Діаграма компонентів Ledger & Escrow Service (C4, рівень 3)

**Шари та компоненти.**

Компоненти описано в таблиці 2.5.

Таблиця 2.5 – Шари та компоненти Ledger & Escrow Service

| Шар | Компонент | Роль | Взаємодія | Вимоги |
| --- | --- | --- | --- | --- |
| Захист (Inbound) | JwtAuthenticationFilter | Перевіряє підпис RS256 і строк дії JWT за кешованими ключами JWKS | Spring Security Filter Chain | [SRS-NFR-SEC-01](srs.md#srs-nfr-sec-01) |
| Захист (Inbound) | AuthorizationGuard | Перевіряє роль користувача для кожного методу | `@PreAuthorize`, Method Security | [SRS-NFR-SEC-02](srs.md#srs-nfr-sec-02) |
| Вхідний | LedgerController, EscrowController | REST-ендпоінти інвестицій, траншів, резервувань; приймають `Idempotency-Key` | Виклики сервісів через інтерфейси (DI) | [SRS-FUN-12](srs.md#srs-fun-12), [SRS-NFR-REL-07](srs.md#srs-nfr-rel-07) |
| Вхідний | RequestValidator | Валідує DTO до виклику бізнес-логіки | Jakarta Bean Validation, `@Valid` | [SRS-NFR-SEC-05](srs.md#srs-nfr-sec-05) |
| Вхідний | GlobalExceptionHandler | Перетворює винятки на відповіді Problem Details (RFC 9457) [31] | `@RestControllerAdvice` | [SRS-NFR-SEC-05](srs.md#srs-nfr-sec-05) |
| Вхідний | DomainEventConsumer | Споживає `PaymentResult`, `TradeExecuted`, `StageApproved` | Spring for Apache Kafka | [ADR-001](adr/0001-choice-of-technology.md) |
| Вхідний | IdempotencyGuard | Відкидає повторні повідомлення та запити за `messageId` і `Idempotency-Key` | Інтерфейсний виклик (DI) | [SRS-NFR-REL-02](srs.md#srs-nfr-rel-02), [SRS-NFR-REL-07](srs.md#srs-nfr-rel-07) |
| Бізнес-логіка | InvestmentSagaOrchestrator | Кроки Saga інвестування та компенсації | Порти `LedgerRepository`, `PaymentGateway`, `EventPublisher` | [SRS-FUN-05](srs.md#srs-fun-05), [SRS-NFR-REL-03](srs.md#srs-nfr-rel-03) |
| Бізнес-логіка | EscrowService | Утримання коштів і вивільнення траншів | Порт `LedgerRepository` | [SRS-FUN-11](srs.md#srs-fun-11), [SRS-FUN-12](srs.md#srs-fun-12) |
| Бізнес-логіка | SettlementService | Резервування під заявки, розрахунок DvP | Порти `LedgerRepository`, `EventPublisher` | [SRS-FUN-13](srs.md#srs-fun-13), [SRS-FUN-14](srs.md#srs-fun-14) |
| Доменне ядро | LedgerDomain | Сутності Account, Posting; перевірка рівності дебету й кредиту | Без залежностей від фреймворків | [SRS-FUN-10](srs.md#srs-fun-10), [SRS-NFR-DATA-01](srs.md#srs-nfr-data-01) |
| Порти | LedgerRepository, EventPublisher, PaymentGateway | Інтерфейси, від яких залежить бізнес-логіка | Dependency Inversion | — |
| Інфраструктура (Outbound) | JpaLedgerAdapter | Реалізує `LedgerRepository`; проводки в одній транзакції | Spring Data JPA, SQL / JDBC | [SRS-NFR-DATA-02](srs.md#srs-nfr-data-02) |
| Інфраструктура (Outbound) | OutboxAdapter, OutboxRelay | Записує події в таблицю outbox у транзакції проводок; публікує їх у Kafka | Spring Data JPA, KafkaTemplate | [SRS-NFR-REL-02](srs.md#srs-nfr-rel-02) |
| Інфраструктура (Outbound) | PaymentProviderClient | Реалізує `PaymentGateway`; тайм-аут 2 с, Circuit Breaker, Retry | Spring RestClient, Resilience4j, REST / HTTPS | [SRS-NFR-REL-06](srs.md#srs-nfr-rel-06) |
| Наскрізний | TelemetryInstrumentation | Метрики, трейси, передача trace-id | Micrometer, OpenTelemetry Java Agent, OTLP / gRPC | [SRS-NFR-OBS-01](srs.md#srs-nfr-obs-01) |

**Принципи побудови.** Контролери та споживач подій не мають доступу до репозиторіїв: усі зміни стану проходять через сервіси бізнес-логіки. Сервіси залежать від портів (Java-інтерфейсів), а не від JPA, Kafka чи HTTP-клієнта; адаптери реалізують порти й підключаються через Spring DI (Dependency Inversion Principle). Доменне ядро `LedgerDomain` не залежить від Spring, що дозволяє тестувати інваріант подвійного запису модульними тестами без контейнерів.

**Опис взаємодії рівнів серверного ядра.** Компоненти Ledger & Escrow Service розташовано у трьох рівнях; залежності спрямовано лише всередину, до доменного ядра.

- **Inbound Layer (вхідний рівень)** — `JwtAuthenticationFilter`, `AuthorizationGuard`, `LedgerController`, `EscrowController`, `RequestValidator`, `GlobalExceptionHandler`, `DomainEventConsumer`, `IdempotencyGuard`. Рівень перетворює зовнішній запит (HTTP або повідомлення Kafka) на виклик прикладного сервісу з перевіреними даними. Рівень не має доступу до репозиторіїв і не містить бізнес-правил.
- **Core Layer (ядро)** — прикладні сервіси `InvestmentSagaOrchestrator`, `EscrowService`, `SettlementService`, доменна модель `LedgerDomain` і порти `LedgerRepository`, `EventPublisher`, `PaymentGateway`. Інваріант подвійного запису перевіряється в `LedgerDomain` до звернення до бази: операція з ненульовою сумою проводок не створюється.
- **Outbound Layer (вихідний рівень)** — адаптери `JpaLedgerAdapter`, `OutboxAdapter` і `OutboxRelay`, `PaymentProviderClient`. Адаптери реалізують порти ядра й ізолюють його від PostgreSQL, Kafka і платіжного провайдера.

Приклад проходження синхронного запиту резервування під заявку (`POST /internal/v1/reservations`):

1. `JwtAuthenticationFilter` перевіряє підпис RS256 токена сервісного облікового запису за кешованими ключами JWKS і строк дії; за помилки повертається 401.
2. `AuthorizationGuard` перевіряє роль `service`; запит з токеном користувача відхиляється з кодом 403.
3. `LedgerController` приймає DTO `CreateReservationRequest`; `RequestValidator` перевіряє формат UUID, діапазон `amount` і відсутність зайвих полів; за помилки `GlobalExceptionHandler` повертає 400 у форматі Problem Details.
4. `IdempotencyGuard` шукає резерв за `orderId`; якщо резерв існує, повертається 200 з наявним резервом без повторного списання.
5. `SettlementService` викликає `LedgerDomain`, який формує пару проводок «рахунок власника → рахунок резерву» з однаковою сумою.
6. `JpaLedgerAdapter` в одній транзакції блокує рядок рахунку (`SELECT ... FOR UPDATE`), перевіряє `balance_minor ≥ amount`, вставляє `journal_entries`, `postings`, `reservations`, оновлює залишок; `OutboxAdapter` у тій самій транзакції записує подію `ReservationCreated`. За нестачі коштів транзакція відкочується, повертається 422.
7. Після фіксації транзакції контролер повертає 201; `OutboxRelay` публікує подію в Kafka окремо від запиту.

Асинхронний шлях відрізняється лише вхідною точкою: `DomainEventConsumer` отримує `PaymentResult`, `IdempotencyGuard` вставляє `messageId` у `processed_messages` у тій самій транзакції, що й зміни стану, і передає подію в `InvestmentSagaOrchestrator`. Правило «вхідний рівень не звертається до репозиторіїв» перевіряється архітектурним тестом ArchUnit у конвеєрі CI.

## 2.4. Контур безпеки програмного рішення (Application Security)

### 2.4.1. Активи та межі довіри

Захищаються три класи активів: грошові залишки та частки (Ledger DB), персональні дані інвесторів і емітентів ([SRS-NFR-COMP-01](srs.md#srs-nfr-comp-01)), облікові дані й токени користувачів (Keycloak). Межі довіри:

- **B1 — Інтернет → API Gateway.** Єдина точка входу зовнішнього трафіку; усі запити неавтентифіковані до перевірки JWT.
- **B2 — API Gateway → сервіси.** Внутрішня мережа кластера; сервіси не довіряють Gateway і повторно перевіряють JWT.
- **B3 — сервіс → сервіс.** Внутрішні ендпоінти `/internal/**` доступні лише іншим сервісам.
- **B4 — платіжний провайдер → API Gateway.** Вебхуки надходять без токена користувача.
- **B5 — сервіси → PostgreSQL, Redis, Kafka.** Доступ лише з подів відповідного сервісу.

### 2.4.2. Автентифікація

- **Користувачі.** OpenID Connect, Authorization Code Flow із PKCE (S256) [33] через Keycloak ([SRS-NFR-SEC-01](srs.md#srs-nfr-sec-01)). Access token — JWT, підписаний RS256, строк дії 5 хв; refresh token — 30 хв з ротацією при кожному використанні: повторне використання старого refresh token анулює всю сесію. Web UI зберігає токени в пам'яті вкладки, а не в `localStorage`, тому вони недоступні після закриття вкладки й не зберігаються на диску. Після оновлення сторінки вебінтерфейс отримує нові токени через чинну сесію Keycloak (`prompt=none`), а в `sessionStorage` зберігає лише ознаку, що вхід уже виконано.
- **Паролі.** Політика realm Keycloak: `hashAlgorithm(argon2)` — Argon2id, 7168 КіБ пам'яті, 5 ітерацій, паралелізм 1, довжина хешу 32 байти (відповідає мінімальній конфігурації OWASP Password Storage Cheat Sheet); мінімальна довжина пароля 12 символів, перевірка на збіг з іменем користувача.
- **Підбір паролів.** Brute Force Detection у Keycloak: після 5 невдалих спроб тимчасове блокування облікового запису на 60 с із подвоєнням інтервалу при наступних серіях, максимум 15 хв.
- **Другий фактор.** TOTP обов'язковий для ролей `issuer`, `verifier`, `admin`, бо їхні дії призводять до руху коштів або змін прав.
- **Сервіси.** OAuth 2.0 Client Credentials; окремий клієнт Keycloak для кожного сервісу з роллю `service`. Секрети клієнтів зберігаються в Kubernetes Secrets із шифруванням etcd і передаються в контейнер змінними середовища; у репозиторії та образах їх немає.
- **Перевірка в сервісах.** Кожен сервіс перевіряє підпис JWT за JWKS (кеш 10 хв), `iss`, `aud`, `exp`; токен з алгоритмом `none` або HS256 відхиляється, оскільки дозволено лише RS256.

### 2.4.3. Авторизація

- **Рівень функцій (RBAC).** `@PreAuthorize` на кожному методі контролера; роль береться з claim `realm_access.roles`. Кожен ендпоінт покрито тестом на відмову 403 для неавторизованої ролі ([SRS-NFR-SEC-02](srs.md#srs-nfr-sec-02)).
- **Рівень об'єктів (захист від BOLA/IDOR).** Ідентифікатор власника береться лише з claim `sub`, а не з тіла чи параметрів запиту. Запити до бази містять умову власника: `WHERE id = :id AND investor_id = :sub` для інвестицій, `owner_id = :sub` для заявок, `verifier_id = :sub` для рішень щодо етапів. Для чужого ресурсу повертається 404, а не 403, що не дозволяє перебором ідентифікаторів з'ясувати, які ресурси існують.
- **Розподіл обов'язків.** Верифікатор не може ухвалити рішення щодо етапу кампанії, де він є емітентом; емітент не може інвестувати у власну кампанію; адміністратор не ухвалює рішень щодо етапів.
- **Внутрішні ендпоінти.** API Gateway не маршрутизує шляхи `/internal/**` (повертає 404). Kubernetes NetworkPolicy [28] дозволяє вхідний трафік до Ledger & Escrow Service лише від подів Matching Engine Service, Distribution Service (API-INT-04) і API Gateway (вебхук); NetworkPolicy діє на рівні порту, тому доступ до окремих внутрішніх шляхів додатково обмежує роль `service` (IM-25).

### 2.4.4. Валідація вхідних даних і захист від ін'єкцій

- **Mass Assignment.** Контролери приймають лише DTO (Java records) з явним переліком полів; сутності JPA ніколи не десеріалізуються із запиту. Поля `status`, `investorId`, `verifierId`, `createdAt` у DTO запитів відсутні. Jackson налаштовано з `FAIL_ON_UNKNOWN_PROPERTIES = true`, що відповідає `additionalProperties: false` у контракті ([2.5](#25-специфікація-міжсервісних-контрактів-та-топологія-api-маршрутів)).
- **Bean Validation.** Обмеження `@Min`, `@Max`, `@Size`, `@Pattern` збігаються з `minimum`, `maximum`, `maxLength`, `pattern` в OpenAPI; помилка повертає 400 у форматі Problem Details без стеку викликів ([SRS-NFR-SEC-05](srs.md#srs-nfr-sec-05)).
- **SQL-ін'єкції.** Запити лише через Spring Data JPA з параметрами (`:param`); побудова SQL конкатенацією рядків позначається SonarQube правилом `java:S2077`, а Quality Gate не пропускає Pull Request з новими порушеннями ([SRS-NFR-QUAL-01](srs.md#srs-nfr-qual-01)).
- **Redis.** Скрипт резервування Lua отримує ідентифікатори лише через `KEYS` і `ARGV`; скрипт завантажується один раз (`SCRIPT LOAD`) і викликається за SHA.
- **Повідомлення Kafka.** Споживач перевіряє схему події та версію `schemaVersion`; повідомлення з невідомою схемою переноситься в топік `*.dlq` без обробки.
- **Розмір запиту.** Фільтр RequestSize в API Gateway обмежує тіло 16 КіБ (413); глибина вкладеності JSON обмежена 20 рівнями (`StreamReadConstraints`).

### 2.4.5. Захист вебхуків платіжного провайдера

Ендпоінт `POST /api/v1/webhooks/payments` перевіряє підпис HMAC-SHA256 від рядка `{X-Timestamp}.{тіло}` спільним секретом провайдера; порівняння виконується за сталий час (`MessageDigest.isEqual`). Мітка часу, старша за 300 с, відхиляється (захист від повторного відтворення); `eventId` записується в `processed_messages`, тому повторна доставка не змінює стан. Сума і `investmentId` з вебхука звіряються з даними Saga: розбіжність переводить Saga у стан ручної перевірки замість підтвердження платежу (`current_step = 'MANUAL_REVIEW'`; планувальник дедлайнів таку Saga не обробляє, IM-19).

### 2.4.6. Обмеження навантаження і транспорт

- **Rate Limiting.** RequestRateLimiter у API Gateway (Token Bucket у Redis): 100 запитів/с на `sub` з короткочасним піком до 200 ([SRS-NFR-SEC-04](srs.md#srs-nfr-sec-04)); для `POST .../orders` — 20 запитів/с, для неавтентифікованих запитів — 10 запитів/с на IP. Перевищення повертає 429 із `Retry-After`.
- **TLS.** Зовнішній трафік — TLS 1.2 або 1.3 ([SRS-NFR-SEC-03](srs.md#srs-nfr-sec-03)); заголовок `Strict-Transport-Security: max-age=31536000`.
- **CORS.** Дозволено лише origin Web UI (`https://app.crowdinvest.local`; для локального запуску Web UI також `http://localhost:5173`, IM-23), методи `GET`, `POST`, `PUT`, `DELETE`, заголовки `Authorization`, `Content-Type`, `Idempotency-Key`; `Access-Control-Allow-Credentials: false`, бо токен передається в заголовку, а не в cookie.
- **Заголовки відповіді.** `Content-Security-Policy: default-src 'self'` для Web UI, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`.

### 2.4.7. Захист даних і секретів

- Персональні дані зберігаються в окремій схемі PostgreSQL; поля ПІБ, РНОКПП, номер телефону шифруються AES-256-GCM на рівні застосунку; ключ шифрування зберігається в Kubernetes Secret і не потрапляє в логи ([SRS-NFR-COMP-01](srs.md#srs-nfr-comp-01)).
- Логи пишуться у форматі JSON; поля `password`, `token`, `authorization`, `iban` маскуються фільтром Logback до запису.
- Файли `.env` занесено до `.gitignore`; Gitleaks у CI блокує злиття за знайденого секрету ([SRS-NFR-SEC-06](srs.md#srs-nfr-sec-06)).

### 2.4.8. Аудит подій безпеки

Подіями безпеки вважаються: невдалі входи та блокування (Keycloak Events), відповіді 401 і 403, рішення щодо етапів, зміни ролей, відхилені вебхуки. Кожна подія записується з `sub`, IP, `traceId` і часом у Loki та зберігається 1 рік. Alertmanager надсилає сповіщення, якщо для одного `sub` за 1 хв зафіксовано понад 20 відповідей 403 або 404 на ендпоінтах з ідентифікаторами (ознака перебору) або якщо надійшло понад 5 вебхуків з недійсним підписом за 5 хв.

### 2.4.9. Ланцюжок постачання

Конвеєр CI блокує злиття, якщо Gitleaks знаходить секрет, Trivy — вразливість рівня Critical в образі, OWASP Dependency-Check — залежність з CVSS ≥ 9,0 ([SRS-NFR-SEC-06](srs.md#srs-nfr-sec-06)). Базові образи — `eclipse-temurin:21-jre` з фіксованим digest; контейнери запускаються від користувача без прав root з файловою системою лише для читання.

### 2.4.10. Відповідність OWASP API Security Top 10 (2023)

Відповідність заходів захисту переліку ризиків OWASP [34] наведено в таблиці 2.6.

Таблиця 2.6 – Відповідність заходів захисту OWASP API Security Top 10

| Ризик | Механізм захисту | Компонент |
| --- | --- | --- |
| API1 Broken Object Level Authorization | Власник лише з `sub`; умова власника в запитах; 404 для чужих ресурсів | Контролери, `JpaLedgerAdapter`, репозиторії Campaign і Matching |
| API2 Broken Authentication | OIDC + PKCE, RS256, 5 хв, ротація refresh token, Argon2id, Brute Force Detection, TOTP | Keycloak, `JwtAuthenticationFilter` |
| API3 Broken Object Property Level Authorization | DTO без службових полів, `FAIL_ON_UNKNOWN_PROPERTIES`, окремі DTO відповіді | `RequestValidator`, контролери |
| API4 Unrestricted Resource Consumption | Rate Limiting, тіло ≤ 16 КіБ, `limit ≤ 100` у пагінації, тайм-аути 2 с | API Gateway, контролери, клієнти Resilience4j |
| API5 Broken Function Level Authorization | `@PreAuthorize`, тести 403, `/internal/**` закрито на Gateway і NetworkPolicy | `AuthorizationGuard`, API Gateway |
| API6 Unrestricted Access to Sensitive Business Flows | Ліміт 20 заявок/с, ідемпотентність грошових операцій, розподіл обов'язків | API Gateway, `IdempotencyGuard` |
| API7 Server Side Request Forgery | Вихідні запити лише на фіксовані URL провайдера й джерел ризиків з конфігурації; URL від користувача не приймаються | `PaymentProviderClient`, клієнти Scoring |
| API8 Security Misconfiguration | CORS allowlist, заголовки безпеки, Problem Details без стеку, контейнери без root | API Gateway, `GlobalExceptionHandler` |
| API9 Improper Inventory Management | Єдиний контракт `openapi.yaml`, версія в шляху `/api/v1`, внутрішні шляхи відокремлено | Репозиторій `docs/api` |
| API10 Unsafe Consumption of APIs | HMAC вебхуків, звірка суми з Saga, валідація схем подій Kafka, Circuit Breaker | Ledger & Escrow Service, `DomainEventConsumer` |

## 2.5. Специфікація міжсервісних контрактів та топологія API-маршрутів

Контракти спроєктовано за підходом API-First Design у форматі OpenAPI 3.0.3 [30]. Деталізовану специфікацію ендпоінтів зафіксовано у файлі [openapi.yaml](api/openapi.yaml); файл проходить валідацію `openapi-spec-validator` і придатний для генерації серверних стабів (OpenAPI Generator, `spring` generator) та клієнтського SDK (`typescript-fetch`).

Відповідність інтерфейсів і операцій наведено в таблиці 2.7.

Таблиця 2.7 – Інтерфейси системи та операції контракту

| Інтерфейс (C4, рівень 2) | Операції | Вимоги |
| --- | --- | --- |
| Web UI → API Gateway → Campaign Service | `POST /api/v1/campaigns/{campaignId}/investments`, `GET /api/v1/investments`, `GET /api/v1/investments/{investmentId}` | [SRS-FUN-04](srs.md#srs-fun-04), [SRS-FUN-05](srs.md#srs-fun-05), [SRS-NFR-REL-07](srs.md#srs-nfr-rel-07) |
| Web UI → API Gateway → Campaign Service | `PUT /api/v1/campaigns/{campaignId}/stages/{stageId}/decision` | [SRS-FUN-12](srs.md#srs-fun-12) |
| Web UI → API Gateway → Campaign Service | `POST` і `GET /api/v1/campaigns`, `GET /api/v1/campaigns/{campaignId}`, `POST .../transitions`, `PUT .../stages/{stageId}/submission` (IM-24) | [SRS-FUN-01](srs.md#srs-fun-01)–[SRS-FUN-03](srs.md#srs-fun-03), [SRS-FUN-12](srs.md#srs-fun-12) |
| Web UI → API Gateway → Matching Engine Service | `POST /api/v1/instruments/{instrumentId}/orders`, `DELETE /api/v1/instruments/{instrumentId}/orders/{orderId}` | [SRS-FUN-14](srs.md#srs-fun-14)–[SRS-FUN-16](srs.md#srs-fun-16) |
| Web UI → API Gateway → Scoring Service | `PUT /api/v1/campaigns/{campaignId}/scoring-profile`, `GET /api/v1/campaigns/{campaignId}/assessment` (IM-21) | [SRS-FUN-06](srs.md#srs-fun-06), [SRS-FUN-07](srs.md#srs-fun-07) |
| Web UI → API Gateway → Portfolio Service | `GET /api/v1/risk-questionnaire`, `GET` і `PUT /api/v1/risk-profile`, `POST /api/v1/portfolio-proposals` (IM-21) | [SRS-FUN-08](srs.md#srs-fun-08), [SRS-FUN-09](srs.md#srs-fun-09) |
| Web UI → API Gateway → Distribution Service | `POST /api/v1/campaigns/{campaignId}/distributions`, `GET /api/v1/distributions/{distributionId}` (IM-22) | [SRS-FUN-17](srs.md#srs-fun-17), [SRS-FUN-18](srs.md#srs-fun-18) |
| Distribution Service → Ledger & Escrow Service | `GET /internal/v1/instruments/{instrumentId}/holders` (IM-22) | [SRS-FUN-17](srs.md#srs-fun-17), [SRS-NFR-REL-06](srs.md#srs-nfr-rel-06) |
| Portfolio Service → Scoring Service | `GET /internal/v1/assessments` (IM-21) | [SRS-FUN-09](srs.md#srs-fun-09), [SRS-NFR-REL-06](srs.md#srs-nfr-rel-06) |
| Платіжний провайдер → API Gateway → Ledger & Escrow Service | `POST /api/v1/webhooks/payments` | [SRS-FUN-05](srs.md#srs-fun-05), [SRS-NFR-REL-02](srs.md#srs-nfr-rel-02) |
| Matching Engine Service → Ledger & Escrow Service | `POST /internal/v1/reservations`, `DELETE /internal/v1/reservations/{orderId}` | [SRS-FUN-14](srs.md#srs-fun-14), [SRS-NFR-REL-06](srs.md#srs-nfr-rel-06) |

**Правила контракту.**

- **Ресурсна модель.** Шляхи використовують іменники множини та вкладеність за належністю (`/campaigns/{id}/investments`). Рішення щодо етапу моделюється як заміна підресурсу `decision` методом `PUT` (ідемпотентна операція), скасування заявки — методом `DELETE`.
- **Ідемпотентність.** Операції, що змінюють грошові залишки, вимагають заголовка `Idempotency-Key` (16–64 символи, `^[A-Za-z0-9_-]+$`). Внутрішнє резервування ідемпотентне за `orderId`: повтор повертає `200` з наявним резервом замість `201`.
- **Асинхронність.** `POST .../orders` повертає `202 Accepted`: заявка прийнята до журналу команд, результат зведення надходить через WebSocket-потік виконань.
- **Безпека.** Схема `bearerAuth` (JWT, RS256, ≤ 5 хв); ролі в claim `realm_access.roles`. Внутрішні виклики автентифікуються токеном сервісного облікового запису (OAuth 2.0 Client Credentials) з роллю `service`.
- **Валідація.** Усі тіла запитів мають `additionalProperties: false`; числові поля — `minimum`/`maximum`; суми — `int64` у копійках.
- **Пагінація.** Списки повертаються курсорною пагінацією: `limit` від 1 до 100 (за замовчуванням 20) і непрозорий `cursor`; зміщення `offset` не використовується, бо при вставках нових записів воно пропускає або дублює елементи.
- **Розмір запиту.** Тіло запиту — не більше 16 КіБ; більший запит відхиляється з кодом `413` на API Gateway.
- **Помилки.** Єдиний формат `application/problem+json` (RFC 9457) з `traceId` для кореляції з Jaeger. Задокументовано `400` (з масивом `errors` для полів), `401` (із заголовком `WWW-Authenticate`), `403`, `404`, `409` (недопустимий перехід стану або конфлікт версії), `422` (порушення бізнес-правила), `413`, `429` (із заголовком `Retry-After`), `500`, `503` (розімкнений Circuit Breaker, із `Retry-After`).

### 2.5.1. Карта інтерфейсних маршрутів системи

Матриця відповідає файлу [openapi.yaml](api/openapi.yaml) один до одного: кожен рядок — одна операція (`operationId`). Зовнішні маршрути проходять через API Gateway, який перевіряє JWT, ліміт частоти й розмір тіла, а потім передає запит контейнеру-обробнику; сервіс повторно перевіряє JWT.

Маршрути наведено в таблиці 2.8.

Таблиця 2.8 – Карта інтерфейсних маршрутів

| ID | Метод | URI | Вхідні параметри / Payload | Призначення | Контейнер-обробник (C4) | Роль | Коди відповіді |
| --- | --- | --- | --- | --- | --- | --- | --- |
| API-REQ-01 | `POST` | `/api/v1/campaigns/{campaignId}/investments` | path `campaignId: uuid`; header `Idempotency-Key: string(16..64)`; body `CreateInvestmentRequest {amountMinor: int64, 100000..100000000}` | Створити інвестицію, зарезервувати суму, запустити Saga (`createInvestment`) | Campaign Service | investor | 201, 400, 401, 403, 404, 409, 413, 422, 429, 500, 503 |
| API-REQ-02 | `GET` | `/api/v1/investments` | query `limit: int32 (1..100, 20)`, `cursor: string(≤128)`, `status: InvestmentStatus` | Список власних інвестицій із курсорною пагінацією (`listMyInvestments`) | Campaign Service | investor | 200, 400, 401, 403, 429, 500 |
| API-REQ-03 | `GET` | `/api/v1/investments/{investmentId}` | path `investmentId: uuid` | Отримати інвестицію (`getInvestment`) | Campaign Service | investor (власна), admin | 200, 400, 401, 403, 404, 429, 500 |
| API-REQ-04 | `PUT` | `/api/v1/campaigns/{campaignId}/stages/{stageId}/decision` | path `campaignId: uuid`, `stageId: uuid`; body `StageDecisionRequest {decision: APPROVED/REJECTED, comment: string(≤500)}` | Рішення щодо етапу робіт (`decideStage`) | Campaign Service | verifier (призначений) | 200, 400, 401, 403, 404, 409, 413, 429, 500 |
| API-REQ-05 | `POST` | `/api/v1/instruments/{instrumentId}/orders` | path `instrumentId: uuid`; header `Idempotency-Key`; body `PlaceOrderRequest {side: BUY/SELL, type: LIMIT/MARKET, priceMinor: int64 (обов'язкова для LIMIT і MARKET BUY), quantity: int64 (1..1000000)}` | Подати заявку на вторинному ринку (`placeOrder`) | Matching Engine Service | investor | 202, 400, 401, 403, 404, 413, 422, 429, 500, 503 |
| API-REQ-06 | `DELETE` | `/api/v1/instruments/{instrumentId}/orders/{orderId}` | path `instrumentId: uuid`, `orderId: uuid` | Скасувати активну заявку (`cancelOrder`) | Matching Engine Service | investor (власник) | 200, 400, 401, 403, 404, 409, 429, 500 |
| API-REQ-07 | `POST` | `/api/v1/webhooks/payments` | header `X-Signature: hex(64)`, `X-Timestamp: int64`; body `PaymentWebhookEvent {eventId: uuid, paymentId: string(≤64), investmentId: uuid, status: SUCCEEDED/FAILED, amountMinor: int64, occurredAt: date-time}` | Прийняти статус платежу від провайдера (`handlePaymentWebhook`) | Ledger & Escrow Service | — (підпис HMAC) | 204, 400, 401, 413, 500, 503 |
| API-INT-01 | `POST` | `/internal/v1/reservations` | body `CreateReservationRequest {orderId: uuid, ownerId: uuid, instrumentId: uuid, side: BUY/SELL, amount: int64}` | Зарезервувати кошти або частки під заявку (`createReservation`) | Ledger & Escrow Service | service | 200, 201, 400, 401, 403, 413, 422, 500, 503 |
| API-INT-02 | `DELETE` | `/internal/v1/reservations/{orderId}` | path `orderId: uuid` | Звільнити резерв заявки (`releaseReservation`) | Ledger & Escrow Service | service | 200, 400, 401, 403, 404, 409, 500 |
| API-REQ-08 | `PUT` | `/api/v1/campaigns/{campaignId}/scoring-profile` | path `campaignId: uuid`; body `ScoringProfileRequest {foundedOn: date, annualRevenueMinor: int64 ≥ 0, industryCode: КВЕД, regionCode: UA-NN, targetReturnBp: 0..10000, returnCapBp: 10000..50000}` | Зберегти дані бізнесу для скорингу (`putScoringProfile`) | Scoring Service | admin | 200, 400, 401, 403, 413, 429, 500 |
| API-REQ-09 | `GET` | `/api/v1/campaigns/{campaignId}/assessment` | path `campaignId: uuid` | Рейтинг, результати моделювання Монте-Карло і ризики регіону (`getCampaignAssessment`, IM-27) | Scoring Service | investor, issuer, admin | 200, 400, 401, 403, 404, 429, 500, 503 |
| API-REQ-10 | `GET` | `/api/v1/risk-questionnaire` | — | Опитувальник профілю ризику (`getRiskQuestionnaire`) | Portfolio Service | investor | 200, 401, 403, 429, 500 |
| API-REQ-11 | `GET`, `PUT` | `/api/v1/risk-profile` | body `RiskAnswers {answers: int32[5], 1..3}` для `PUT` | Отримати або визначити профіль ризику (`getRiskProfile`, `putRiskProfile`) | Portfolio Service | investor | 200, 400, 401, 403, 404, 413, 429, 500 |
| API-REQ-12 | `POST` | `/api/v1/portfolio-proposals` | body `PortfolioProposalRequest {amountMinor: int64, 100000..100000000}` | Пропозиція розподілу суми між кампаніями (`createPortfolioProposal`) | Portfolio Service | investor | 200, 400, 401, 403, 413, 422, 429, 500, 503 |
| API-INT-03 | `GET` | `/internal/v1/assessments` | — | Оцінки кампаній у стані `FUNDRAISING` (`listFundraisingAssessments`) | Scoring Service | service | 200, 401, 403, 500 |
| API-REQ-13 | `POST` | `/api/v1/campaigns/{campaignId}/distributions` | path `campaignId: uuid`; header `Idempotency-Key`; body `CreateDistributionRequest {amountMinor: int64 ≥ 0, recordDate: date}` | Ініціювати розподіл прибутку (`createDistribution`) | Distribution Service | issuer (емітент кампанії), admin | 202, 400, 401, 403, 404, 409, 413, 422, 429, 500 |
| API-REQ-14 | `GET` | `/api/v1/distributions/{distributionId}` | path `distributionId: uuid` | Стан розподілу прибутку (`getDistribution`) | Distribution Service | issuer (емітент кампанії), admin | 200, 400, 401, 403, 404, 429, 500 |
| API-INT-04 | `GET` | `/internal/v1/instruments/{instrumentId}/holders` | path `instrumentId: uuid`; query `asOf: date-time` | Реєстр власників часток на момент часу (`getHolderRegister`) | Ledger & Escrow Service | service | 200, 400, 401, 403, 500 |
| API-REQ-15 | `POST` | `/api/v1/campaigns` | body `CreateCampaignRequest {title, contractType: FORWARD/REVENUE_SHARE, targetAmountMinor: int64, sharePriceMinor: int64, fundingDeadline: date-time, terms: ContractTerms, issuer: IssuerProfileRequest, stages: StagePlan[1..10]}` | Створити кампанію в стані `DRAFT` (`createCampaign`, IM-24) | Campaign Service | issuer | 201, 400, 401, 403, 413, 422, 429, 500 |
| API-REQ-16 | `GET` | `/api/v1/campaigns` | query `limit`, `cursor`, `status: CampaignStatus` | Список кампаній; чернетки бачать лише їхній емітент і адміністратор (`listCampaigns`, IM-24) | Campaign Service | investor, issuer, verifier, admin | 200, 400, 401, 403, 429, 500 |
| API-REQ-17 | `GET` | `/api/v1/campaigns/{campaignId}` | path `campaignId: uuid` | Картка кампанії з даними бізнесу, умовами й етапами (`getCampaign`, IM-24, IM-27) | Campaign Service | investor, issuer, verifier, admin | 200, 400, 401, 403, 404, 429, 500 |
| API-REQ-18 | `POST` | `/api/v1/campaigns/{campaignId}/transitions` | body `CampaignTransitionRequest {targetStatus: CampaignStatus, reason: string(≤500)}` | Перехід кампанії за скінченним автоматом (`transitionCampaign`, IM-24) | Campaign Service | admin | 200, 400, 401, 403, 404, 409, 413, 429, 500 |
| API-REQ-19 | `PUT` | `/api/v1/campaigns/{campaignId}/stages/{stageId}/submission` | path `campaignId: uuid`, `stageId: uuid` | Подати етап робіт на перевірку (`submitStage`, IM-24) | Campaign Service | issuer (емітент кампанії) | 200, 400, 401, 403, 404, 409, 429, 500 |

Канал, що не описується OpenAPI 3.0:

Його параметри наведено в таблиці 2.9.

Таблиця 2.9 – Канал WebSocket

| ID | Протокол | URI | Повідомлення | Обробник | Роль |
| --- | --- | --- | --- | --- | --- |
| API-WS-01 | WebSocket (WSS) | `/ws/v1/instruments/{instrumentId}/executions` | Виконання власних заявок (`orderId`, `filledQuantity`, `priceMinor`, `status`) і агрегований стакан (10 рівнів цін) | Matching Engine Service | investor |

Під час рукостискання WebSocket токен передається в заголовку `Sec-WebSocket-Protocol` (браузерний WebSocket не підтримує заголовок `Authorization`); строк дії токена перевіряється й під час з'єднання, після його спливу сервер закриває з'єднання з кодом 4401. Виконання надсилаються лише власнику заявки.

### 2.5.2. Наскрізні потоки даних

**DF-1. Інвестування в кампанію (API-REQ-01, API-REQ-07).**

1. Web UI надсилає `POST /api/v1/campaigns/{campaignId}/investments` через HTTPS (TLS 1.2+) з `Authorization: Bearer`, `Idempotency-Key` і тілом до 16 КіБ. Перед цим браузер виконує preflight-запит CORS, який Gateway пропускає лише для origin Web UI.
2. API Gateway перевіряє підпис і строк дії JWT, ліміт 100 запитів/с на `sub`, розмір тіла (більший — 413), додає заголовок `traceparent` і передає запит у Campaign Service.
3. Campaign Service перевіряє роль `investor`, DTO і ключ ідемпотентності; виконує скрипт Lua в Redis, що атомарно зменшує `campaign:{id}:remaining` (нестача залишку — 422).
4. В одній транзакції Campaign DB створюються запис `investments` у статусі `RESERVED` і подія `InvestmentReserved` в `campaign_outbox`; клієнт отримує 201 з `Location`.
5. `OutboxRelay` публікує подію в Kafka (ключ розділу — `campaignId`). Ledger & Escrow Service створює `saga_instances` і викликає платіжного провайдера (тайм-аут 2 с, до 3 спроб).
6. Campaign Service отримує `paymentUrl` подією `InvestmentPaymentPending`; інвестор переходить на сторінку оплати провайдера. Провайдер надсилає вебхук `POST /api/v1/webhooks/payments`; Gateway пропускає його без JWT, Ledger перевіряє HMAC, мітку часу та `eventId`, проводить кошти на ескроу-рахунок і публікує `InvestmentConfirmed`.
7. Campaign Service споживає подію й змінює статус на `CONFIRMED`; Notification Service надсилає лист. Web UI отримує новий статус через `GET /api/v1/investments/{investmentId}` (опитування з інтервалом 2 с, не довше 60 с).

**DF-2. Подання заявки на вторинному ринку (API-REQ-05, API-INT-01, API-WS-01).**

1. Web UI надсилає `POST /api/v1/instruments/{instrumentId}/orders` з `Idempotency-Key`; Gateway застосовує ліміт 20 заявок/с на `sub`.
2. Matching Engine Service перевіряє роль і DTO (для `LIMIT` обов'язкова `priceMinor`), бере `ownerId` з `sub` і викликає `POST /internal/v1/reservations` з токеном сервісного облікового запису (тайм-аут 2 с, Circuit Breaker). Розімкнений Circuit Breaker — 503 з `Retry-After`; нестача коштів — 422.
3. Після резервування команда `PlaceOrder` записується в топік `orders.commands` з ключем `instrumentId`; клієнт отримує 202.
4. Потік книги заявок читає команду, зводить заявку за пріоритетом ціни та часу й публікує `TradeExecuted`.
5. Ledger & Escrow Service однією транзакцією виконує розрахунок «поставка проти оплати» і публікує `TradeSettled`.
6. Виконання надходить власнику через WebSocket `API-WS-01`.

**DF-3. Підтвердження етапу робіт (API-REQ-04).**

1. Верифікатор надсилає `PUT .../stages/{stageId}/decision`; Campaign Service перевіряє, що `work_stages.verifier_id = sub` (інакше 404), що етап у стані `SUBMITTED` і версію запису (конфлікт — 409).
2. В одній транзакції фіксується рішення, перехід у `campaign_transitions` і подія `StageApproved` в outbox.
3. Ledger & Escrow Service споживає подію, вивільняє транш з ескроу-рахунку на рахунок емітента і публікує `TrancheReleased`; повторна подія відкидається за `processed_messages`.

### 2.5.3. Мережеві обмеження

Обмеження наведено в таблиці 2.10.

Таблиця 2.10 – Мережеві обмеження

| Обмеження | Значення | Де застосовується |
| --- | --- | --- |
| Максимальний розмір тіла | 16 КіБ; більший запит — 413 | API Gateway (RequestSize), Ledger для внутрішніх запитів |
| Пагінація | Курсорна; `limit` 1..100, за замовчуванням 20; курсор кодує `(createdAt, id)` останнього елемента | API-REQ-02 |
| Ліміт частоти | 100 запитів/с на `sub`; 20 запитів/с для API-REQ-05; 10 запитів/с на IP без токена | API Gateway |
| CORS | Лише origin Web UI: `https://app.crowdinvest.local`, локально `http://localhost:5173` (IM-23); без credentials; той самий перелік діє для рукостискання WebSocket (IM-28) | API Gateway |
| Тайм-аути | 2 с для синхронних міжсервісних викликів; 30 с на запит на Gateway | Клієнти Resilience4j, API Gateway |
| Конфіденційні дані в URL | Заборонені; у шляхах лише UUID, токени лише в заголовках | Усі маршрути |

## 2.6. Моделювання користувацького досвіду та транзакційних сценаріїв

### 2.6.1. Діаграма прецедентів

Діаграму прецедентів побудовано в CASE-засобі StarUML за нотацією UML 2.5 (рисунок 2.4). Межа системи — «Платформа краудінвестингу»; первинні актори розташовані ліворуч, вторинні — праворуч.

Прецеденти системи показано на рисунку 2.4.

![Діаграма прецедентів](png/use_case_diagram.png)

Рисунок 2.4 – Діаграма прецедентів системи

**Актори.**

Акторів описано в таблиці 2.11.

Таблиця 2.11 – Актори системи

| Актор | Тип | Опис |
| --- | --- | --- |
| Користувач | Первинний, абстрактний | Узагальнення всіх ролей; входить у систему через OpenID Connect |
| Інвестор | Первинний | Успадковує «Користувач»; інвестує, торгує частками, отримує виплати |
| Бізнес-емітент | Первинний | Успадковує «Користувач»; створює кампанії, звітує про етапи та виручку |
| Верифікатор | Первинний | Успадковує «Користувач»; ухвалює рішення щодо етапів робіт |
| Адміністратор | Первинний | Успадковує «Користувач»; модерує кампанії, призначає верифікаторів, переглядає аудит |
| Платіжний провайдер | Вторинний | Приймає оплату, здійснює виплати та повернення |
| Поштовий сервер | Вторинний | Доставляє сповіщення |
| Джерела даних про ризики | Вторинний | Надають погодні дані та дані про небезпечні території для скорингу |

**Прецеденти та зв'язки.**

Прецеденти наведено в таблиці 2.12.

Таблиця 2.12 – Прецеденти та зв'язки

| Прецедент | Актори | Зв'язки |
| --- | --- | --- |
| Увійти в систему | Користувач | — |
| Пройти опитувальник профілю ризику | Інвестор | — |
| Отримати пропозицію портфеля | Інвестор | `«include»` Розрахувати рейтинг кампанії |
| **UC-01 Інвестувати в кампанію** | Інвестор, Платіжний провайдер | `«include»` Зарезервувати суму в межах залишку; `«include»` Провести оплату; `«extend»` Компенсувати резерв [оплату не отримано за 15 хв або відхилено] |
| **UC-02 Подати заявку на вторинному ринку** | Інвестор | `«include»` Зарезервувати кошти або частки; `«extend»` Розрахуватися за угодою [заявку зведено]; `«extend»` Відхилити заявку [нестача коштів або часток] |
| Скасувати заявку | Інвестор | `«include»` Звільнити резерв |
| Створити кампанію | Бізнес-емітент | `«include»` Розрахувати рейтинг кампанії |
| Розрахувати рейтинг кампанії | Джерела даних про ризики | — |
| Звітувати про виконання етапу | Бізнес-емітент | — |
| Ухвалити рішення щодо етапу | Верифікатор | `«extend»` Вивільнити транш [рішення = APPROVED] |
| Розподілити прибуток | Бізнес-емітент, Платіжний провайдер | `«include»` Зафіксувати реєстр власників; `«include»` Здійснити виплату |
| Модерувати кампанію | Адміністратор | `«include»` Призначити верифікатора |
| Переглянути аудиторський журнал | Адміністратор | — |
| Надіслати сповіщення | Поштовий сервер | `«extend»` для Вивільнити транш, Розрахуватися за угодою, Здійснити виплату |

### 2.6.2. UC-01. Інвестувати в кампанію

Паспорт прецедента наведено в таблиці 2.13.

Таблиця 2.13 – Паспорт прецедента UC-01

| Поле | Значення |
| --- | --- |
| ID та назва | UC-01. Інвестувати в кампанію та зарезервувати кошти на ескроу |
| Первинний актор | Інвестор |
| Вторинні актори | Платіжний провайдер; Поштовий сервер |
| Короткий опис | Інвестор купує частки кампанії за фіксованою ціною; сума резервується в межах залишку кампанії, оплачується через платіжного провайдера і зараховується на ескроу-рахунок кампанії до підтвердження етапів робіт |
| Пов'язані вимоги | [SRS-FUN-04](srs.md#srs-fun-04), [SRS-FUN-05](srs.md#srs-fun-05), [SRS-FUN-10](srs.md#srs-fun-10), [SRS-FUN-11](srs.md#srs-fun-11), [SRS-NFR-PERF-01](srs.md#srs-nfr-perf-01), [SRS-NFR-REL-07](srs.md#srs-nfr-rel-07) |

**Preconditions (передумови).**

*Продуктові:*

1. Користувач автентифікований, access token дійсний (строк дії ≤ 5 хв), роль `investor`.
2. Користувач не є емітентом цієї кампанії.
3. Кампанія у статусі `FUNDRAISING`, `funding_deadline > now`, залишок кампанії ≥ 1000,00 грн (`A_min = 100000` копійок).
4. Відкрито сторінку кампанії з ціною частки, залишком і полем суми.

*Інфраструктурні:*

1. Campaign Service, Ledger & Escrow Service, API Gateway і Keycloak мають статус готовності `UP` (`/actuator/health/readiness`).
2. Ключ Redis `campaign:{id}:remaining` ініціалізовано значенням `target_amount_minor − SUM(amount_minor)` інвестицій у статусах `RESERVED`, `PAYMENT_PENDING`, `CONFIRMED`; скрипт `reserve.lua` завантажено (`SCRIPT LOAD`).
3. У Ledger DB існують рахунки `ESCROW` кампанії та `CLEARING` платформи; сума `tranche_bp` етапів кампанії дорівнює 10000.
4. Circuit Breaker клієнта платіжного провайдера у стані `CLOSED`; Kafka приймає записи з `acks = all`.

**Main Success Scenario (Happy Path).**

Кроки наведено в таблиці 2.14.

Таблиця 2.14 – Основний потік UC-01

| Крок | Дія актора | Реакція та відповідь системи |
| --- | --- | --- |
| 1 | Інвестор вводить суму 2500,00 грн і натискає «Інвестувати» | Web UI формує `Idempotency-Key` (UUID) і надсилає `POST /api/v1/campaigns/{campaignId}/investments` з `{"amountMinor": 250000}` та `Authorization: Bearer` |
| 2 | — | API Gateway перевіряє підпис RS256 і строк дії JWT, ліміт 100 запитів/с на `sub`, розмір тіла ≤ 16 КіБ, додає `traceparent` і передає запит у Campaign Service |
| 3 | — | Campaign Service перевіряє роль `investor` (`@PreAuthorize`), валідує DTO (`100000 ≤ amountMinor ≤ 100000000`), виконує `SELECT ... FROM investments WHERE investor_id = :sub AND idempotency_key = :key` — запису немає; `SELECT status, share_price_minor, issuer_id FROM campaigns WHERE id = :campaignId` — статус `FUNDRAISING`, `250000 mod share_price_minor = 0`, емітент ≠ `sub` |
| 4 | — | `EVALSHA reserve.lua 1 campaign:{id}:remaining 250000` повертає `1` (залишок атомарно зменшено); `SET reservation:{investmentId} 250000 EX 900` |
| 5 | — | Транзакція Campaign DB: `INSERT INTO investments (status = 'RESERVED', shares = amount / share_price, idempotency_key)`, `INSERT INTO campaign_outbox (event_type = 'InvestmentReserved')`; `COMMIT`. Відповідь `201 Created` з `Location` і тілом `Investment {status: RESERVED}`; затримка p95 ≤ 200 мс |
| 6 | — | `OutboxRelay` публікує `InvestmentReserved` (ключ розділу — `campaignId`). Ledger & Escrow Service у транзакції Ledger DB вставляє `msgId` у `processed_messages` і створює `saga_instances (status = 'STARTED', deadline_at = now + 15 хв)` |
| 7 | — | `PaymentProviderClient` викликає `POST /payments` провайдера з `orderRef = investmentId`, `amount = 250000` і ключем ідемпотентності `investmentId` (тайм-аут 2 с, Circuit Breaker); отримує `ACCEPTED` і `paymentUrl`. Saga переходить у `AWAITING_PAYMENT`, публікується `InvestmentPaymentPending`; Campaign Service встановлює `investments.status = 'PAYMENT_PENDING'` і `payment_url` |
| 8 | Інвестор бачить статус «Очікує оплати» і натискає «Перейти до оплати» | Web UI опитує `GET /api/v1/investments/{investmentId}` кожні 2 с; отримавши `PAYMENT_PENDING`, показує кнопку з `paymentUrl` |
| 9 | Інвестор вводить дані картки на сторінці провайдера і підтверджує оплату | Дані картки вводяться лише на сторінці провайдера й не надходять у систему. Провайдер надсилає `POST /api/v1/webhooks/payments` зі статусом `SUCCEEDED` |
| 10 | — | Ledger & Escrow Service перевіряє HMAC-SHA256 підпис, вік мітки часу ≤ 300 с, відсутність `eventId` у `processed_messages`, збіг `amountMinor` і `investmentId` із Saga. Транзакція Ledger DB: `SELECT ... FROM accounts WHERE id IN (:escrow, :clearing, :clearingShares, :shares) FOR UPDATE`; `INSERT journal_entries`; `INSERT postings` (`ESCROW +250000`, `CLEARING −250000`, `SHARES +5` інвестора, `CLEARING −5` у частках кампанії, IM-18); відкладений тригер перевіряє суму проводок = 0; `UPDATE saga_instances SET status = 'COMPLETED'`; outbox `InvestmentConfirmed`; `COMMIT`; відповідь провайдеру `204` |
| 11 | — | Campaign Service споживає `InvestmentConfirmed`: `UPDATE investments SET status = 'CONFIRMED', version = version + 1`; `DEL reservation:{investmentId}`. Якщо `campaign:{id}:remaining = 0`, кампанія переходить у `ESCROW` із записом у `campaign_transitions`. Notification Service надсилає лист |
| 12 | Інвестор бачить статус «Підтверджено» і кількість придбаних часток | Наступний запит опитування повертає `CONFIRMED`; Web UI припиняє опитування |

**Postconditions (постумови).**

1. `investments`: запис у статусі `CONFIRMED` з кількістю часток `amount / share_price`; ключ ідемпотентності зберігається, і повтор запиту протягом 24 год повертає ту саму інвестицію.
2. Redis: `campaign:{id}:remaining` зменшено на суму інвестиції; ключ `reservation:{investmentId}` видалено.
3. Ledger DB: операція з чотирма проводками, сума яких дорівнює 0 окремо для копійок і для часток; залишок ескроу-рахунку кампанії збільшено на суму інвестиції, рахунок часток інвестора — на кількість придбаних часток (IM-18); `saga_instances.status = 'COMPLETED'`; `eventId` вебхука записано в `processed_messages`.
4. Події `InvestmentReserved`, `InvestmentPaymentPending`, `InvestmentConfirmed` опубліковано в Kafka (`published_at` заповнено); у Jaeger є повний трейс з одним `traceId`.
5. Якщо залишок став нульовим: кампанія у статусі `ESCROW`, перехід зафіксовано в `campaign_transitions`.

**Alternative Flows.**

Потоки наведено в таблиці 2.15.

Таблиця 2.15 – Альтернативні та виняткові потоки UC-01

| ID потоку | Тип | Старт із кроку | Умова-тригер | Повернення на крок |
| --- | --- | --- | --- | --- |
| AF-01A | Помилка бізнес-валідації | 3 | `amountMinor mod share_price_minor ≠ 0` | 1 |
| AF-01B | Помилка бізнес-валідації | 4 | Скрипт Lua повертає `0`: залишок кампанії менший за суму | 1 |
| AF-01C | Зміна бізнес-параметрів | 8 | Інвестор відмовляється від оплати на сторінці провайдера | 1 (нова інвестиція) або завершення |

*AF-01A. Сума не кратна ціні частки.*

Кроки наведено в таблиці 2.16.

Таблиця 2.16 – Потік AF-01A

| Крок | Дія актора | Реакція та відповідь системи |
| --- | --- | --- |
| 1 | — | Campaign Service повертає `422` (`type: .../problems/amount-not-multiple`, `detail`: «Сума має бути кратною 500,00 грн»); Redis і база не змінюються |
| 2 | Інвестор бачить підказку з найближчою меншою допустимою сумою і приймає її | Web UI підставляє суму; повернення на крок 1 з новим `Idempotency-Key` |

*AF-01B. Залишку кампанії недостатньо.*

Кроки наведено в таблиці 2.17.

Таблиця 2.17 – Потік AF-01B

| Крок | Дія актора | Реакція та відповідь системи |
| --- | --- | --- |
| 1 | — | Скрипт Lua не змінює `remaining` і повертає `0`; Campaign Service повертає `422` (`type: .../problems/insufficient-remaining`) з поточним залишком у полі `detail` |
| 2 | Інвестор погоджується інвестувати весь доступний залишок | Web UI підставляє залишок, округлений вниз до кратного ціні частки; повернення на крок 1 |

*AF-01C. Інвестор відмовляється від оплати.*

Кроки наведено в таблиці 2.18.

Таблиця 2.18 – Потік AF-01C

| Крок | Дія актора | Реакція та відповідь системи |
| --- | --- | --- |
| 1 | Інвестор натискає «Скасувати» на сторінці провайдера | Провайдер надсилає вебхук зі статусом `FAILED`; Ledger перевіряє підпис і `eventId` |
| 2 | — | Saga переходить у `COMPENSATING`; Campaign Service за подією `InvestmentFailed` виконує `INCRBY campaign:{id}:remaining 250000` і `UPDATE investments SET status = 'FAILED'`; Saga — `COMPENSATED` |
| 3 | Інвестор бачить «Оплату скасовано, резерв знято» і може почати інвестування знову | Повернення на крок 1 або завершення сценарію |

**Exception Flows.**

*EF-01A. Платіжний провайдер недоступний.* Умова тригеру: на кроці 7 три спроби `POST /payments` завершилися тайм-аутом 2 с або Circuit Breaker розімкнений.

Кроки наведено в таблиці 2.19.

Таблиця 2.19 – Потік EF-01A

| Крок | Дії для UI / користувача | Технічні дії сервера та БД |
| --- | --- | --- |
| 1 | Статус «Очікує оплати» без кнопки оплати | Ledger повторює виклик із затримками 2 і 4 с; розімкнений Circuit Breaker зараховується як невдала спроба без мережевого виклику |
| 2 | «Платіжна система тимчасово недоступна. Кошти не списано, резерв скасовано» | Після третьої спроби: `saga.status := COMPENSATING`; подія `InvestmentFailed`; Campaign Service виконує `INCRBY` залишку і `investments.status := FAILED`; лист інвестору |

*EF-01B. Кошти списано, але вебхук не надійшов.* Умова тригеру: провайдер провів оплату, але вебхук не доставлено (Ledger недоступний або мережевий збій) до `saga.deadline`.

Кроки наведено в таблиці 2.20.

Таблиця 2.20 – Потік EF-01B

| Крок | Дії для UI / користувача | Технічні дії сервера та БД |
| --- | --- | --- |
| 1 | Статус «Очікує підтвердження оплати» | Провайдер повторює доставку вебхука; кожна відповідь, відмінна від 2xx, ініціює повтор на стороні провайдера |
| 2 | — | Після `deadline_at` планувальник знаходить Saga за індексом `saga_instances (deadline_at)` і викликає `GET /payments/{investmentId}` провайдера |
| 3 | «Оплату підтверджено» | Якщо провайдер повертає `SUCCEEDED`, виконуються проводки кроку 10 основного сценарію і `InvestmentConfirmed` |
| 4 | «Оплату не завершено, резерв скасовано» | Інакше `POST /payments/{investmentId}/cancel` і компенсація, як у EF-01A |
| 5 | «Оплата надійшла після скасування. Кошти буде повернуто на картку протягом 3 робочих днів» | Якщо вебхук `SUCCEEDED` надходить для Saga у стані `COMPENSATED`, Ledger викликає `POST /payments/{investmentId}/refund`, встановлює `saga.status := REFUNDED`, публікує `InvestmentRefunded`; лист інвестору |

*EF-01C. Збій Campaign DB після резервування в Redis.* Умова тригеру: на кроці 5 транзакція не зафіксована (втрата з'єднання з PostgreSQL, тайм-аут пулу з'єднань).

Кроки наведено в таблиці 2.21.

Таблиця 2.21 – Потік EF-01C

| Крок | Дії для UI / користувача | Технічні дії сервера та БД |
| --- | --- | --- |
| 1 | «Сервіс тимчасово недоступний. Спробуйте за 30 с. Кошти не списано» | Транзакцію відкочено; `INCRBY campaign:{id}:remaining 250000`; відповідь `503` з `Retry-After: 30` і `traceId` |
| 2 | Повторне натискання через 30 с з тим самим `Idempotency-Key` | Запит обробляється з кроку 3; інвестиції з цим ключем немає, тому сценарій виконується спочатку |
| 3 | — | Якщо процес зупинився до `INCRBY`, ключ `reservation:{investmentId}` зникає через 900 с, і процес звірки повертає суму в `remaining` |

*EF-01D. Збій Ledger DB під час підтвердження оплати.* Умова тригеру: на кроці 10 транзакція Ledger DB не зафіксована.

Кроки наведено в таблиці 2.22.

Таблиця 2.22 – Потік EF-01D

| Крок | Дії для UI / користувача | Технічні дії сервера та БД |
| --- | --- | --- |
| 1 | Статус «Очікує підтвердження оплати» | Транзакцію відкочено повністю (проводки, Saga, outbox, `processed_messages`); провайдеру повертається `503`, тому він повторює вебхук |
| 2 | «Оплату підтверджено» | Повторний вебхук обробляється як на кроці 10; часткове проведення неможливе, бо всі зміни входять в одну транзакцію |

### 2.6.3. UC-02. Подати заявку на вторинному ринку

Паспорт прецедента наведено в таблиці 2.23.

Таблиця 2.23 – Паспорт прецедента UC-02

| Поле | Значення |
| --- | --- |
| ID та назва | UC-02. Подати лімітну заявку на купівлю частки і розрахуватися за угодою |
| Первинний актор | Інвестор (покупець) |
| Вторинні актори | Поштовий сервер |
| Короткий опис | Інвестор подає лімітну заявку на купівлю часток інструмента; кошти резервуються в момент подання, заявка зводиться з протилежними заявками за пріоритетом ціни та часу, розрахунок «поставка проти оплати» виконується однією транзакцією |
| Пов'язані вимоги | [SRS-FUN-13](srs.md#srs-fun-13), [SRS-FUN-14](srs.md#srs-fun-14), [SRS-FUN-15](srs.md#srs-fun-15), [SRS-NFR-PERF-03](srs.md#srs-nfr-perf-03), [SRS-NFR-PERF-04](srs.md#srs-nfr-perf-04), [SRS-NFR-REL-04](srs.md#srs-nfr-rel-04) |

**Preconditions (передумови).**

*Продуктові:*

1. Користувач автентифікований, роль `investor`.
2. Кампанія-інструмент у статусі `ESCROW`, `STAGES_IN_PROGRESS` або `SALES` (первинний збір завершено).
3. Залишок грошового рахунку інвестора ≥ `priceMinor × quantity`.
4. Відкрито сторінку інструмента; WebSocket `API-WS-01` підключено, показано стакан (10 рівнів цін).

*Інфраструктурні:*

1. Екземпляр Matching Engine Service, якому призначено розділ інструмента в `orders.commands`, відновив книгу зі знімка і журналу команд і має статус `UP`.
2. Circuit Breaker клієнта Matching → Ledger у стані `CLOSED`.
3. Топік `orders.commands` має `replication.factor ≥ 1` (3 у цільовому розгортанні) і приймає записи з `acks = all`.

**Main Success Scenario (Happy Path).**

Кроки наведено в таблиці 2.24.

Таблиця 2.24 – Основний потік UC-02

| Крок | Дія актора | Реакція та відповідь системи |
| --- | --- | --- |
| 1 | Інвестор обирає «Купити», тип «Лімітна», ціну 520,00 грн і кількість 10 та натискає «Подати заявку» | Web UI формує `Idempotency-Key` і надсилає `POST /api/v1/instruments/{instrumentId}/orders` з `{"side": "BUY", "type": "LIMIT", "priceMinor": 52000, "quantity": 10}` |
| 2 | — | API Gateway перевіряє JWT, ліміт 20 заявок/с на `sub`, розмір тіла і передає запит у Matching Engine Service |
| 3 | — | Matching Engine Service перевіряє роль `investor` і DTO (для `LIMIT` поле `priceMinor` обов'язкове); `orderId := UUIDv5(sub, Idempotency-Key)`, тому повторний запит отримує той самий `orderId`; `ownerId := sub` |
| 4 | — | Виклик `POST /internal/v1/reservations` з токеном сервісного облікового запису: `{orderId, ownerId, instrumentId, side: BUY, amount: 520000}` (тайм-аут 2 с). Ledger у транзакції блокує рахунок `CASH` інвестора (`FOR UPDATE`), перевіряє `balance_minor ≥ 520000`, проводить `CASH −520000`, `RESERVED_CASH +520000`, вставляє `reservations (status = 'ACTIVE')` і outbox `ReservationCreated`; відповідь `201` |
| 5 | — | Команда `PlaceOrder` записується в `orders.commands` з ключем `instrumentId` (`acks = all`); клієнт отримує `202 Accepted` з `Order {status: NEW}`; затримка p95 ≤ 100 мс |
| 6 | Інвестор бачить «Заявку прийнято» | Потік книги інструмента читає команду і виконує алгоритм 2.6.4: найкращий `ask` — 500,00 грн × 10 часток; угода за ціною заявки, що стояла в книзі (500,00 грн); публікується `TradeExecuted {tradeId, buyOrderId, sellOrderId, priceMinor: 50000, buyPriceMinor: 52000, quantity: 10}` (IM-20) |
| 7 | — | Ledger споживає `TradeExecuted`, перевіряє `tradeId` у `processed_messages` і в одній транзакції виконує розрахунок «поставка проти оплати»: `RESERVED_CASH(покупець) −500000`, `CASH(продавець) +500000`, `RESERVED_SHARES(продавець) −10`, `SHARES(покупець) +10`; різниця ціни `RESERVED_CASH −20000`, `CASH(покупець) +20000` повертається покупцю; резерви — `CONSUMED`; outbox `TradeSettled` |
| 8 | Інвестор бачить статус «Виконано», 10 часток у портфелі і повернення 200,00 грн | Matching Engine Service надсилає виконання власникам обох заявок через `API-WS-01`; Notification Service надсилає лист не пізніше ніж за 60 с |

**Postconditions (постумови).**

1. Заявка у статусі `FILLED`; команда `PlaceOrder` і угода збережені в журналі `orders.commands`, тому стан книги відтворюється після перезапуску.
2. Ledger DB: дві операції (резервування і розрахунок) зі збалансованими проводками; частки продавця передано покупцю в тій самій транзакції, що й кошти; резерви у статусі `CONSUMED`; різницю між лімітною ціною і ціною угоди повернуто на рахунок `CASH`.
3. `processed_messages` містить `tradeId`; повторна доставка `TradeExecuted` не змінює залишків.
4. Подія `TradeSettled` опублікована; Distribution Service використовуватиме оновлений реєстр власників.

**Alternative Flows.**

Потоки наведено в таблиці 2.25.

Таблиця 2.25 – Альтернативні та виняткові потоки UC-02

| ID потоку | Тип | Старт із кроку | Умова-тригер | Повернення на крок |
| --- | --- | --- | --- | --- |
| AF-02A | Помилка бізнес-валідації | 4 | Залишок рахунку `CASH` менший за `priceMinor × quantity` | 1 |
| AF-02B | Зміна бізнес-параметрів | 6 | Протилежних заявок за ціною ≤ лімітної немає або їх недостатньо; інвестор вирішує скасувати залишок | Завершення сценарію |

*AF-02A. Нестача коштів.*

Кроки наведено в таблиці 2.26.

Таблиця 2.26 – Потік AF-02A

| Крок | Дія актора | Реакція та відповідь системи |
| --- | --- | --- |
| 1 | — | Ledger відкочує транзакцію і повертає `422` (`type: .../problems/insufficient-funds`); Matching Engine Service не записує команду і повертає клієнту `422` |
| 2 | Інвестор зменшує кількість до доступної суми | Web UI показує доступний залишок і максимальну кількість часток за вказаною ціною; повернення на крок 1 |

*AF-02B. Заявку виконано частково, інвестор скасовує залишок.*

Кроки наведено в таблиці 2.27.

Таблиця 2.27 – Потік AF-02B

| Крок | Дія актора | Реакція та відповідь системи |
| --- | --- | --- |
| 1 | — | Алгоритм 2.6.4 виконує 4 частки; залишок 6 часток стає в книгу на рівні 520,00 грн; статус `PARTIALLY_FILLED`; розрахунок за 4 частками — як на кроці 7 |
| 2 | Інвестор натискає «Скасувати залишок» | `DELETE /api/v1/instruments/{instrumentId}/orders/{orderId}`; сервіс перевіряє `owner_id = sub` (для чужої заявки — `404`) і записує команду `CancelOrder` |
| 3 | — | Потік книги видаляє залишок із черги рівня і публікує `OrderCancelled`; Ledger споживає подію після розрахунку попередніх угод заявки (той самий розділ `matching.events`) і проводить `RESERVED_CASH −312000`, `CASH +312000`, резерв — `RELEASED` (IM-20, [ADR-003](adr/0003-reservation-release-from-event-stream.md)) |
| 4 | Інвестор бачить статус «Скасовано», виконано 4 з 10 | Відповідь `200` з `Order {status: CANCELLED, remainingQuantity: 0}` |

**Exception Flows.**

*EF-02A. Ledger недоступний під час резервування.* Умова тригеру: на кроці 4 тайм-аут 2 с або розімкнений Circuit Breaker.

Кроки наведено в таблиці 2.28.

Таблиця 2.28 – Потік EF-02A

| Крок | Дії для UI / користувача | Технічні дії сервера та БД |
| --- | --- | --- |
| 1 | «Сервіс розрахунків тимчасово недоступний. Заявку не подано, кошти не заблоковано» | Matching Engine Service не записує команду в журнал і повертає `503` з `Retry-After: 5` |
| 2 | — | Якщо стався тайм-аут, а Ledger встиг зафіксувати резерв, Matching Engine Service ставить у чергу компенсацію `DELETE /internal/v1/reservations/{orderId}` з повторами; виклик ідемпотентний, відповідь `404` вважається успіхом |
| 3 | Повторне подання з тим самим `Idempotency-Key` | Той самий `orderId`; Ledger повертає `200` з наявним резервом або створює новий; сценарій продовжується з кроку 5 |

*EF-02B. Kafka недоступна після резервування.* Умова тригеру: на кроці 5 запис `PlaceOrder` не підтверджено (`acks = all`) за 2 с.

Кроки наведено в таблиці 2.29.

Таблиця 2.29 – Потік EF-02B

| Крок | Дії для UI / користувача | Технічні дії сервера та БД |
| --- | --- | --- |
| 1 | «Заявку не подано, кошти розблоковано. Спробуйте пізніше» | Matching Engine Service викликає `DELETE /internal/v1/reservations/{orderId}`; Ledger повертає кошти з `RESERVED_CASH` на `CASH`; клієнту — `503` |

*EF-02C. Збій Ledger DB під час розрахунку за угодою.* Умова тригеру: на кроці 7 транзакція розрахунку не зафіксована.

Кроки наведено в таблиці 2.30.

Таблиця 2.30 – Потік EF-02C

| Крок | Дії для UI / користувача | Технічні дії сервера та БД |
| --- | --- | --- |
| 1 | «Угоду виконано, розрахунок обробляється» | Транзакцію відкочено повністю; offset `TradeExecuted` не підтверджено, споживач повторює обробку з експоненційною затримкою; кошти покупця і частки продавця залишаються в резерві |
| 2 | — | Якщо відставання споживача перевищує 1000 повідомлень понад 5 хв, Alertmanager надсилає сповіщення ([SRS-NFR-OBS-02](srs.md#srs-nfr-obs-02)) |
| 3 | «Виконано» | Після відновлення бази угода розраховується один раз завдяки перевірці `tradeId` у `processed_messages` |

*EF-02D. Перезапуск екземпляра рушія.* Умова тригеру: процес Matching Engine Service зупинився після кроку 5.

Кроки наведено в таблиці 2.31.

Таблиця 2.31 – Потік EF-02D

| Крок | Дії для UI / користувача | Технічні дії сервера та БД |
| --- | --- | --- |
| 1 | WebSocket-з'єднання розірвано; Web UI показує «Відновлення з'єднання» | Kubernetes перезапускає под; книга завантажується зі знімка Matching Snapshot DB і дочитується з `orders.commands` від `journal_offset + 1` (RTO ≤ 60 с); команди з уже обробленими `orderId` пропускаються |
| 2 | Після перепідключення інвестор бачить актуальний статус заявки | Під час рукостискання WebSocket сервер надсилає поточний стан активних заявок власника |

Алгоритми, що формалізують реакцію сервера в UC-02 (зведення заявки), UC-01 (Saga інвестування) і в прецеденті «Розподілити прибуток», наведено нижче.

Позначення: `:=` — присвоювання; `=` — порівняння; `AND`, `OR`, `NOT` — логічні операції; `X[i]` — i-й елемент масиву X (нумерація з 1); `|X|` — кількість елементів; `∅` — порожня множина. Блоки схем: овал — початок або кінець; паралелограм — ввід або вивід; прямокутник — процес; ромб — рішення.

### 2.6.4. Алгоритм зведення заявки за пріоритетом ціни та часу

**Вхідні дані:** заявка `o = (id, ownerId, side, type, p, q)`, де `p` — ціна в копійках, `q` — кількість часток; рівні цін протилежної сторони `L[1..m]`, впорядковані за пріоритетом ціни (для `BUY` — `asks` за зростанням, для `SELL` — `bids` за спаданням); черга рівня `k` — `Q[k][1..n_k]` у порядку надходження.

**Вихідні дані:** статус заявки, множина угод `T`, невиконаний залишок `rem`.

1. Якщо `o.q ≤ 0 OR (o.type = LIMIT AND o.p ≤ 0)`, то `status := REJECTED`; перейти до кроку 8. Для ринкової заявки `o.p ≥ 0`: `0` — без обмеження ціни, `o.p > 0` — гранична ціна захисту (IM-12).
2. `rem := o.q`; `T := ∅`; `k := 1`; `stp := false`.
3. Поки `rem > 0 AND k ≤ m`:
   1. Якщо `(o.type = LIMIT OR o.p > 0) AND ((o.side = BUY AND o.p < L[k].price) OR (o.side = SELL AND o.p > L[k].price))`, то вийти з циклу (для ринкової заявки `o.p` — гранична ціна захисту, IM-12).
   2. `j := 1`.
   3. Поки `rem > 0 AND j ≤ n_k`:
      1. Якщо `Q[k][j].ownerId = o.ownerId`, то `stp := true` (Self-Trade Prevention) і перейти до кроку 4.
      2. `x := MIN(rem, Q[k][j].rem)`; `T := T ∪ {(o.id, Q[k][j].id, L[k].price, x)}`; `rem := rem − x`; `Q[k][j].rem := Q[k][j].rem − x`.
      3. Якщо `Q[k][j].rem = 0`, то видалити `Q[k][j]` і `n_k := n_k − 1`; інакше `j := j + 1`.
   4. Якщо `n_k = 0`, то видалити `L[k]` і `m := m − 1`; інакше `k := k + 1`.
4. Якщо `rem = 0`, то `status := FILLED`; перейти до кроку 8.
5. Якщо `o.type = MARKET OR stp`, то `status := CANCELLED`; `release := rem`; перейти до кроку 8.
6. Додати `(o.id, rem)` у кінець черги рівня `o.p` власної сторони.
7. Якщо `rem < o.q`, то `status := PARTIALLY_FILLED`; інакше `status := NEW`.
8. Вивід: `status`, `T`, `rem`.

Блок-схему алгоритму наведено на рисунку 2.5.

```mermaid
flowchart TD
  A0([Початок]) --> A1[/"Ввід: o = (id, ownerId, side, type, p, q); L[1..m] — рівні цін протилежної сторони; Q[k][1..n_k] — черга рівня k"/]
  A1 --> A2{"o.q ≤ 0 OR (o.type = LIMIT AND o.p ≤ 0)"}
  A2 -- Так --> A3["status := REJECTED"]
  A3 --> AOUT
  A2 -- Ні --> A4["rem := o.q; T := ∅; k := 1; stp := false"]
  A4 --> A5{"rem > 0 AND k ≤ m"}
  A5 -- Ні --> A16
  A5 -- Так --> A6{"(o.type = LIMIT OR o.p > 0) AND ((o.side = BUY AND o.p < L[k].price) OR (o.side = SELL AND o.p > L[k].price))"}
  A6 -- Так --> A16
  A6 -- Ні --> A7["j := 1"]
  A7 --> A8{"rem > 0 AND j ≤ n_k"}
  A8 -- Ні --> A13{"n_k = 0"}
  A8 -- Так --> A9{"Q[k][j].ownerId = o.ownerId"}
  A9 -- Так --> A9s["stp := true"]
  A9s --> A16
  A9 -- Ні --> A10["x := MIN(rem, Q[k][j].rem); T := T ∪ {(o.id, Q[k][j].id, L[k].price, x)}; rem := rem − x; Q[k][j].rem := Q[k][j].rem − x"]
  A10 --> A11{"Q[k][j].rem = 0"}
  A11 -- Так --> A12["Видалити Q[k][j]; n_k := n_k − 1"]
  A12 --> A8
  A11 -- Ні --> A9a["j := j + 1"]
  A9a --> A8
  A13 -- Так --> A14["Видалити L[k]; m := m − 1"]
  A14 --> A5
  A13 -- Ні --> A15["k := k + 1"]
  A15 --> A5
  A16{"rem = 0"}
  A16 -- Так --> A17["status := FILLED"]
  A16 -- Ні --> A18{"o.type = MARKET OR stp"}
  A18 -- Так --> A19["status := CANCELLED; release := rem"]
  A18 -- Ні --> A20["Додати (o.id, rem) у кінець черги рівня o.p власної сторони"]
  A20 --> A21{"rem < o.q"}
  A21 -- Так --> A22["status := PARTIALLY_FILLED"]
  A21 -- Ні --> A23["status := NEW"]
  A17 --> AOUT
  A19 --> AOUT
  A22 --> AOUT
  A23 --> AOUT
  AOUT[/"Вивід: status, T, rem"/] --> AEND([Кінець])
```

Рисунок 2.5 – Блок-схема алгоритму зведення заявки

**Обробка крайових випадків.** Порожня книга (`m = 0`) пропускає цикл: лімітна заявка лягає в книгу зі статусом `NEW`, ринкова — скасовується з `T = ∅` і повним звільненням резерву. Кожна ітерація внутрішнього циклу або зменшує `rem` щонайменше на 1, або збільшує `j`, або завершує зведення (Self-Trade Prevention); кожна ітерація зовнішнього циклу або видаляє рівень, або збільшує `k`, тому кількість ітерацій не перевищує `m + Σ n_k` і зациклення неможливе. Добуток `x × L[k].price` не перевищує 10^6 × 10^8 = 10^14 і вміщується в `int64`. Якщо вхідна заявка натрапляє на заявку того самого власника, зведення припиняється, а невиконаний залишок вхідної заявки скасовується зі звільненням резерву; заявки інших власників, виконані до цього моменту, зберігаються. Тому лімітна заявка лягає в книгу лише тоді, коли протилежна сторона вичерпана або її найкраща ціна не перетинається з `o.p`, і після кроку 6 виконується `best_bid < best_ask` — книга ніколи не схрещена. Алгоритм виконується одним потоком для кожного інструмента ([SRS-NFR-SCAL-02](srs.md#srs-nfr-scal-02)), тому конкурентна зміна `Q[k][j]` виключена.

### 2.6.5. Алгоритм Saga інвестування з компенсацією

**Вхідні дані:** інвестор `u`, кампанія `c`, сума `a` у копійках, ключ ідемпотентності `key`; константи `A_min = 100000`, `A_max = 100000000`, `N_max = 3` (ліміт спроб платежу), `τ = 15 хв` (строк очікування результату платежу).

1. Якщо `IDEMPOTENCY(u, key) ≠ NULL`, то повернути збережену відповідь.
2. Якщо `c.status ≠ FUNDRAISING`, то повернути `409`.
3. Якщо `a < A_min OR a > A_max OR a mod c.share_price ≠ 0`, то повернути `422`.
4. `r := RESERVE(c.id, a)` (скрипт Lua: `DECRBY` за умови `remaining ≥ a`). Якщо `r = 0`, повернути `422` (нестача залишку); якщо `r = −1`, повернути `404`.
5. В одній транзакції Campaign DB: `inv := INSERT(status := RESERVED)`; запис події `InvestmentReserved` в outbox. Якщо транзакцію не зафіксовано, то `RELEASE(c.id, a)` (`INCRBY`) і повернути `503`. Інакше повернути `201` зі статусом `RESERVED`. Ledger & Escrow Service, отримавши `InvestmentReserved`, в одній транзакції Ledger DB створює `saga := (status := STARTED, step := REQUEST_PAYMENT, attempts := 0, deadline := now + τ)` і записує `msgId` у `PROCESSED_MESSAGES`.
6. Поки `saga.attempts < N_max`:
   1. `resp := PAYMENT.CREATE(inv.id, a)` з тайм-аутом 2 с через Circuit Breaker.
   2. Якщо `resp = ACCEPTED`, то `inv.status := PAYMENT_PENDING`; `inv.paymentUrl := resp.paymentUrl`; `saga.status := AWAITING_PAYMENT`; перейти до кроку 7.
   3. `saga.attempts := saga.attempts + 1`; затримка `2^saga.attempts` с.
7. Якщо `saga.attempts = N_max`, перейти до кроку 9 (компенсація).
8. Очікування події `PaymentResult` (надходить вебхуком платіжного провайдера, API-REQ-07) до `saga.deadline`. Подія з `msgId`, що є в `PROCESSED_MESSAGES`, ігнорується. Якщо `PaymentResult.status = SUCCEEDED AND now ≤ saga.deadline`, то в одній транзакції: `E := entry(INVESTMENT)`; `P[1] := (ESCROW(c), +a)`; `P[2] := (CLEARING, −a)`; `P[3] := (SHARES(u, c), +a / c.share_price)`; `P[4] := (CLEARING(c), −a / c.share_price)`; перевірка `P[1].amount + P[2].amount = 0` і `P[3].amount + P[4].amount = 0` (IM-18); `inv.status := CONFIRMED`; `saga.status := COMPLETED`; подія `InvestmentConfirmed`. Якщо `REMAINING(c.id) = 0`, то `c.status := ESCROW`. Завершити. Якщо до `saga.deadline` подію не отримано, то `st := PAYMENT.STATUS(inv.id)`; якщо `st = SUCCEEDED`, то виконати проведення, як для `SUCCEEDED`; інакше `PAYMENT.CANCEL(inv.id)` і перейти до кроку 9.
9. Компенсація: `saga.status := COMPENSATING`; `RELEASE(c.id, a)`; `inv.status := FAILED`; `saga.status := COMPENSATED`; подія `InvestmentFailed`.
10. Якщо `PaymentResult.status = SUCCEEDED` надходить для Saga у стані `COMPENSATED` (оплату завершено після компенсації), то `PAYMENT.REFUND(inv.id, a)`; `saga.status := REFUNDED`; подія `InvestmentRefunded`.

Кроки 1–5 виконує Campaign Service, кроки 6–10 — Ledger & Escrow Service. Присвоєння `inv.status`, `inv.paymentUrl` і `RELEASE` у кроках 6–10 виконує Campaign Service за подіями Saga (`InvestmentPaymentPending`, `InvestmentConfirmed`, `InvestmentFailed`), оскільки таблиця `investments` належить Campaign DB.

Блок-схему алгоритму наведено на рисунку 2.6.

```mermaid
flowchart TD
  B0([Початок]) --> B1[/"Ввід: u — інвестор, c — кампанія, a — сума в копійках, key — Idempotency-Key"/]
  B1 --> B2{"IDEMPOTENCY(u, key) ≠ NULL"}
  B2 -- Так --> B2a[/"Вивід: збережена відповідь"/]
  B2a --> BEND
  B2 -- Ні --> B3{"c.status ≠ FUNDRAISING"}
  B3 -- Так --> B3a[/"Вивід: 409 Conflict"/]
  B3a --> BEND
  B3 -- Ні --> B4{"a < A_min OR a > A_max OR a mod c.share_price ≠ 0"}
  B4 -- Так --> B4a[/"Вивід: 422 Unprocessable Entity"/]
  B4a --> BEND
  B4 -- Ні --> B5["r := RESERVE(c.id, a) — Lua: DECRBY за умови remaining ≥ a"]
  B5 --> B6{"r = 1"}
  B6 -- Ні --> B6a[/"Вивід: 422 нестача залишку (r = 0) OR 404 (r = −1)"/]
  B6a --> BEND
  B6 -- Так --> B7["inv := INSERT(status := RESERVED); outbox := InvestmentReserved — транзакція Campaign DB"]
  B7 --> B7e{"Транзакція зафіксована"}
  B7e -- Ні --> B7f["RELEASE(c.id, a) — INCRBY"]
  B7f --> B7g[/"Вивід: 503 Service Unavailable"/]
  B7g --> BEND
  B7e -- Так --> B7h[/"Вивід: 201 Created, inv.status = RESERVED"/]
  B7h --> B7s["Ledger, подія InvestmentReserved: saga := (status := STARTED, step := REQUEST_PAYMENT, attempts := 0, deadline := now + 15 хв) — транзакція Ledger DB"]
  B7s --> B8{"saga.attempts < 3"}
  B8 -- Ні --> B14
  B8 -- Так --> B9["resp := PAYMENT.CREATE(inv.id, a) — тайм-аут 2 с, Circuit Breaker"]
  B9 --> B10{"resp = ACCEPTED"}
  B10 -- Ні --> B11["saga.attempts := saga.attempts + 1; delay := 2^saga.attempts с"]
  B11 --> B8
  B10 -- Так --> B12["inv.status := PAYMENT_PENDING; inv.paymentUrl := resp.paymentUrl; saga.status := AWAITING_PAYMENT; saga.step := AWAIT_PAYMENT"]
  B12 --> B13{"Отримано PaymentResult (msgId ∉ PROCESSED) AND now ≤ saga.deadline"}
  B13 -- Ні --> B13q{"st := PAYMENT.STATUS(inv.id); st = SUCCEEDED"}
  B13q -- Так --> B16
  B13q -- Ні --> B13c["PAYMENT.CANCEL(inv.id)"]
  B13c --> B14["saga.status := COMPENSATING; RELEASE(c.id, a); inv.status := FAILED; saga.status := COMPENSATED; outbox := InvestmentFailed"]
  B14 --> B19{"Надійшов PaymentResult.status = SUCCEEDED для saga.status = COMPENSATED"}
  B19 -- Ні --> BEND
  B19 -- Так --> B20["PAYMENT.REFUND(inv.id, a); saga.status := REFUNDED; outbox := InvestmentRefunded"]
  B20 --> BEND
  B13 -- Так --> B15{"PaymentResult.status = SUCCEEDED"}
  B15 -- Ні --> B14
  B15 -- Так --> B16["E := entry(INVESTMENT); P[1] := (ESCROW(c), +a); P[2] := (CLEARING, −a); ASSERT P[1].amount + P[2].amount = 0; inv.status := CONFIRMED; saga.status := COMPLETED; outbox := InvestmentConfirmed"]
  B16 --> B17{"REMAINING(c.id) = 0"}
  B17 -- Так --> B18["c.status := ESCROW"]
  B17 -- Ні --> BEND
  B18 --> BEND([Кінець])
```

Рисунок 2.6 – Блок-схема алгоритму Saga інвестування

**Обробка крайових випадків.** Цикл платежу обмежений `N_max = 3` спробами з експоненційною затримкою; очікування результату обмежене `τ`, після чого фоновий планувальник знаходить Saga за індексом `saga_instances (deadline_at)` і запускає компенсацію. Повторна доставка `PaymentResult` відкидається Idempotent Consumer. Якщо сервіс зупинився після кроку 4 і до кроку 5, резерв у Redis повертається після закінчення TTL ключа `reservation:{investmentId}`. Розмикання Circuit Breaker платіжного провайдера трактується як невдала спроба і не блокує потік обробки.

### 2.6.6. Алгоритм розподілу прибутку методом найбільшого залишку

**Вхідні дані:** `D` — сума до розподілу в копійках; `H[1..n]` — власники часток на дату розподілу; `s[i]` — кількість часток власника `H[i]`.

**Вихідні дані:** `pay[1..n]` — виплати в копійках, для яких `Σ pay[i] = D`.

1. `S := Σ s[i]`, `i ∈ [1..n]`.
2. Якщо `D < 0 OR n = 0 OR S = 0`, то повернути помилку некоректних вхідних даних.
3. Якщо `D = 0`, то `pay[i] := 0` для всіх `i`; завершити.
4. Для `i := 1..n`: `num := D × s[i]` (128-бітна арифметика, `Math.multiplyHigh` або `BigInteger`); `pay[i] := FLOOR(num / S)`; `r[i] := num mod S`.
5. `R := D − Σ pay[i]`; виконується `0 ≤ R < n`, оскільки кожна частка округлюється вниз менше ніж на 1 копійку.
6. `idx` := індекси `1..n`, впорядковані за `r[i]` за спаданням, за рівності `r[i]` — за `H[i].id` за зростанням (детермінований порядок).
7. Для `t := 1..R`: `pay[idx[t]] := pay[idx[t]] + 1`.
8. Якщо `Σ pay[i] ≠ D`, то повернути помилку інваріанта і скасувати розподіл.
9. Вивід `pay[1..n]`; ключ ідемпотентності виплати `H[i]` := `distributionId + H[i].id`.

Блок-схему алгоритму наведено на рисунку 2.7.

```mermaid
flowchart TD
  C0([Початок]) --> C1[/"Ввід: D — сума до розподілу, копійки; H[1..n] — власники; s[i] — кількість часток H[i] на дату розподілу"/]
  C1 --> C2["S := Σ s[i], i ∈ [1..n]"]
  C2 --> C3{"D < 0 OR n = 0 OR S = 0"}
  C3 -- Так --> C3a[/"Вивід: помилка — некоректні вхідні дані"/]
  C3a --> CEND
  C3 -- Ні --> C4{"D = 0"}
  C4 -- Так --> C4a[/"Вивід: pay[i] := 0 для всіх i"/]
  C4a --> CEND
  C4 -- Ні --> C5["i := 1; Σpay := 0"]
  C5 --> C6{"i ≤ n"}
  C6 -- Так --> C7["num := D × s[i] — 128-бітна арифметика; pay[i] := FLOOR(num / S); r[i] := num mod S; Σpay := Σpay + pay[i]; i := i + 1"]
  C7 --> C6
  C6 -- Ні --> C8["R := D − Σpay — гарантовано 0 ≤ R < n"]
  C8 --> C9["idx := індекси 1..n, впорядковані за r[i] спаданням; за рівності r — за H[i].id зростанням"]
  C9 --> C10["t := 1"]
  C10 --> C11{"t ≤ R"}
  C11 -- Так --> C12["pay[idx[t]] := pay[idx[t]] + 1; t := t + 1"]
  C12 --> C11
  C11 -- Ні --> C13{"Σ pay[i] = D"}
  C13 -- Ні --> C13a[/"Вивід: помилка інваріанта, розподіл скасовано"/]
  C13a --> CEND
  C13 -- Так --> C14[/"Вивід: pay[1..n]; ключ ідемпотентності виплати := distributionId + H[i].id"/]
  C14 --> CEND([Кінець])
```

Рисунок 2.7 – Блок-схема алгоритму розподілу прибутку

**Обробка крайових випадків.** Порожній реєстр або нульова кількість часток виключають ділення на нуль. Добуток `D × s[i]` може перевищити `int64` (10^12 × 10^7), тому використовується 128-бітна арифметика. Детермінований порядок за `H[i].id` гарантує однаковий результат при повторному обчисленні після збою, а ключ ідемпотентності виключає подвійну виплату ([SRS-FUN-18](srs.md#srs-fun-18)).

### 2.6.7. Бальна модель рейтингу і моделювання дохідності методом Монте-Карло

Підрозділ доповнено під час реалізації (IM-14): у 1.2 обрано поєднання бальної моделі і моделювання Монте-Карло, але шкали факторів, ваги і закони розподілу не були визначені. Значення нижче є параметрами за замовчуванням прототипу, задаються конфігурацією Scoring Service і підлягають калібруванню на реальних даних.

**Бальна модель ([SRS-FUN-06](srs.md#srs-fun-06)).** Кожен фактор повертає бал від 0 до 10 000 (більший бал — менший ризик); рейтинг — зважена сума балів, ваги в базисних пунктах у сумі дорівнюють 10 000.

Фактори наведено в таблиці 2.32.

Таблиця 2.32 – Фактори бальної моделі рейтингу

| Фактор | Вхідні дані | Шкала балів | Вага, б. п. |
| --- | --- | --- | --- |
| Історія бізнесу | Дата заснування | Лінійно від 2000 (новий бізнес) до 10 000 (5 років і більше) | 1500 |
| Розмір | Річна виручка | Менше 1 000 000,00 грн — 3000; менше 10 000 000,00 грн — 6000; інакше — 9000 | 1500 |
| Галузь | Код КВЕД (розділ) | Таблиця балів за розділом, за замовчуванням 6000 | 1500 |
| Погодний ризик регіону | Імовірність несприятливого сезону `p_w` | `10 000 − p_w` | 2000 |
| Воєнний ризик регіону | Частка замінованих угідь `m`, відстань до зони бойових дій `d`, км | `(10 000 − m) × min(1, d / 200)` | 3500 |

Клас рейтингу: A — від 8000, B — від 6000, C — від 4000, D — менше 4000. Імовірність невиконання контракту для моделювання лінійно залежить від рейтингу: `PD = PD_max × (10 000 − score) / 10 000`.

**Моделювання дохідності ([SRS-FUN-07](srs.md#srs-fun-07)).** У сценарії `i ∈ [1..N]`, `N = 10 000`: з імовірністю `PD` контракт не виконано, і множник повернення дорівнює частці відшкодування `ρ`; інакше обсяг продукції `V ~ N(1, σ_V)` і ціна реалізації `P ~ N(1, σ_P)` відносно плану, обмежені знизу нулем, а множник `M = min(cap, (1 + r) × V × P)`, де `r` — цільова дохідність контракту, `cap` — мультиплікатор повернення з `contract_terms`. Дохідність сценарію — `M − 1`. Вихід: очікувана дохідність (середнє), імовірність збитку (частка сценаріїв з `M < 1`) і Value at Risk з довірчим рівнем 95 % — втрата на рівні 5-го перцентиля дохідності (0, якщо 5-й перцентиль не від'ємний). Генератор випадкових чисел ініціалізується фіксованим seed, тому результат відтворюваний.

**Обробка крайових випадків.** Ваги, що не дають у сумі 10 000, і частки поза діапазоном від 0 до 10 000 б. п. відхиляються під час створення моделі. За нульових волатильностей і `PD = 0` дохідність кожного сценарію дорівнює `r`; за `PD = 1` — `ρ − 1`. Обчислення не стосуються грошових сум, тому виконуються в типі `double`, а результати округлюються до базисних пунктів.

**Параметри моделювання і кешування.** Параметри прототипу за замовчуванням (IM-21): `σ_V = 2000` б. п., `σ_P = 1500` б. п., `PD_max = 3000` б. п., `ρ = 3000` б. п., `N = 10 000`; seed обчислюється з ідентифікатора кампанії, тому повторний розрахунок дає той самий результат. Дані про погодні й воєнні ризики регіону запитуються в джерел з тайм-аутом 2 с; результат зберігається в Scoring DB на 1 год або до зміни даних бізнесу. Якщо джерело не відповіло, повертається збережена оцінка з ознакою `stale`, а за її відсутності — 503.

### 2.6.8. Алгоритм визначення профілю ризику і розподілу суми між кампаніями

Підрозділ доповнено під час реалізації (IM-21): Розділ 1 і SRS ([SRS-FUN-08](srs.md#srs-fun-08), [SRS-FUN-09](srs.md#srs-fun-09)) визначали три профілі ризику, але не містили питань опитувальника, правила визначення профілю і правила розподілу суми.

**Профіль ризику.** Опитувальник містить 5 питань (строк вкладення, допустиме тимчасове зменшення вкладення, досвід інвестування, частка заощаджень, реакція на зниження вартості на 15 %), кожне з трьома варіантами відповіді, що оцінюються балами 1, 2 і 3. Сума балів `S ∈ [5..15]` визначає профіль: `S ≤ 8` — консервативний, `S ≤ 11` — помірний, інакше — агресивний.

**Розподіл суми.** Вхідні дані: сума `A` у копійках (`A_min = 100000 ≤ A ≤ A_max = 100000000`), профіль `P`, множина пропозицій `O` — кампаній у стані `FUNDRAISING` з балом рейтингу `s`, класом `g` і ціною частки `p`.

1. `E := {o ∈ O : g(o) ∈ G(P), s(o) > 0, p(o) ≤ A}`, де `G(консервативний) = {A}`, `G(помірний) = {A, B}`, `G(агресивний) = {A, B, C}`; кампанії класу D не пропонуються.
2. Упорядкувати `E` за спаданням `s`, за рівності — за ідентифікатором; залишити не більше `K = 5` перших.
3. Для кожної кампанії: `a_i := ⌊A · s_i / Σ s⌋`, `n_i := ⌊a_i / p_i⌋`.
4. Якщо для деякої кампанії `n_i · p_i < A_min`, вилучити з `E` таку кампанію з найменшим балом і повернутися до кроку 3. Якщо `E = ∅`, повернути порожню пропозицію.
5. `L := A − Σ n_i · p_i`. Поки існує кампанія з `p_i ≤ L`: у порядку спадання залишків `a_i − n_i · p_i` для кожної кампанії, якщо `p_i ≤ L`, то `n_i := n_i + 1`, `L := L − p_i`.
6. Повернути частки `n_i`, суми `n_i · p_i` і розподілену суму `A − L`.

Усі обчислення виконуються в цілих числах (копійках), множення — з контролем переповнення. Результат — рекомендація: інвестиції створюються окремо через API-REQ-01, і Campaign Service перевіряє залишок кампанії. Нерозподілений залишок `L` менший за ціну частки кожної обраної кампанії.

## 2.7. Проєктування та документування моделей даних

Шар збереження даних реалізовано за принципом Database per Service: кожен сервіс володіє власною базою PostgreSQL 16, а посилання між базами різних сервісів є логічними (ідентифікатор UUID без зовнішнього ключа). Узгодженість між базами забезпечується подіями Kafka через Transactional Outbox ([ADR-001](adr/0001-choice-of-technology.md)). Нижче наведено схеми баз, задіяних у критичних сценаріях: Campaign DB, Ledger DB, Matching Snapshot DB і Distribution DB, а також структуру ключів Redis.

Загальні правила для всіх баз:

- первинні ключі сутностей — `uuid` версії 7 (генерується застосунком; монотонний за часом, що зменшує фрагментацію B-Tree індексу); журнальні таблиці з високою інтенсивністю вставок — `bigint GENERATED ALWAYS AS IDENTITY`;
- грошові суми — `bigint` у копійках ([SRS-NFR-DATA-01](srs.md#srs-nfr-data-01)); кількості часток — `bigint`; частки у відсотках — `int` у базисних пунктах (1 б. п. = 0,01 %);
- час — `timestamptz` (UTC);
- статуси — типи `ENUM` PostgreSQL з тими самими значеннями, що й у [openapi.yaml](api/openapi.yaml);
- оптимістичне блокування — стовпець `version int` для сутностей, які змінюються конкурентно;
- журнальні таблиці (`campaign_transitions`, `journal_entries`, `postings`) доступні лише для `INSERT`: права `UPDATE` і `DELETE` для ролі застосунку відкликано ([SRS-NFR-DATA-02](srs.md#srs-nfr-data-02)).

### 2.7.1. Campaign DB

Схему бази даних наведено на рисунку 2.8.

```mermaid
erDiagram
  ISSUERS ||--o{ CAMPAIGNS : "створює"
  CAMPAIGNS ||--|| CONTRACT_TERMS : "має умови"
  CAMPAIGNS ||--|{ WORK_STAGES : "складається з"
  CAMPAIGNS ||--o{ INVESTMENTS : "отримує"
  CAMPAIGNS ||--o{ CAMPAIGN_TRANSITIONS : "журналює"

  ISSUERS {
    uuid id PK
    uuid user_id UK "sub з JWT Keycloak"
    varchar legal_name "255"
    varchar region_code "8, код області"
    varchar industry_code "16, КВЕД"
    date founded_on
    timestamptz created_at
    timestamptz updated_at
    int version "оптимістичне блокування"
  }
  CAMPAIGNS {
    uuid id PK
    uuid issuer_id FK
    varchar title "200"
    contract_type contract_type "FORWARD, REVENUE_SHARE"
    campaign_status status "DRAFT, FUNDRAISING, ESCROW, STAGES_IN_PROGRESS, SALES, DISTRIBUTION, COMPLETED, CANCELLED"
    bigint target_amount_minor "копійки, більше 0"
    bigint share_price_minor "копійки, більше 0"
    bigint total_shares "target / share_price"
    char currency "3, ISO 4217"
    timestamptz funding_deadline
    timestamptz created_at
    timestamptz updated_at
    timestamptz deleted_at "soft delete лише для DRAFT"
    int version
  }
  CONTRACT_TERMS {
    uuid campaign_id PK, FK
    varchar product_unit "16, для FORWARD"
    bigint product_quantity_milli "для FORWARD"
    int discount_bp "базисні пункти"
    int revenue_share_bp "для REVENUE_SHARE"
    int return_cap_bp "мультиплікатор повернення"
  }
  WORK_STAGES {
    uuid id PK
    uuid campaign_id FK
    smallint seq "UK разом з campaign_id"
    varchar title "200"
    int tranche_bp "сума по кампанії 10000"
    stage_status status "PENDING, SUBMITTED, APPROVED, REJECTED"
    uuid verifier_id "sub призначеного верифікатора"
    timestamptz submitted_at
    timestamptz decided_at
    int version
  }
  INVESTMENTS {
    uuid id PK
    uuid campaign_id FK
    uuid investor_id "sub з JWT"
    bigint amount_minor "копійки, більше 0"
    bigint shares
    investment_status status "RESERVED, PAYMENT_PENDING, CONFIRMED, CANCELLED, FAILED"
    varchar idempotency_key "64, UK з investor_id"
    varchar payment_url "2048, для PAYMENT_PENDING"
    uuid saga_id "логічне посилання на Ledger DB"
    timestamptz created_at
    timestamptz updated_at
    int version
  }
  CAMPAIGN_TRANSITIONS {
    bigint id PK "identity"
    uuid campaign_id FK
    campaign_status from_status
    campaign_status to_status
    uuid actor_id
    varchar reason "500"
    timestamptz occurred_at
  }
  PROCESSED_MESSAGES {
    varchar consumer_group PK "128"
    uuid message_id PK
    timestamptz processed_at
  }
  CAMPAIGN_OUTBOX {
    uuid id PK
    varchar aggregate_type "64"
    uuid aggregate_id
    varchar event_type "128"
    jsonb payload
    varchar traceparent "55, W3C Trace Context"
    timestamptz created_at
    timestamptz published_at "NULL до публікації"
  }
```

Рисунок 2.8 – Схема Campaign DB

Призначення таблиць наведено в таблиці 2.33.

Таблиця 2.33 – Таблиці Campaign DB

| Таблиця | Призначення | Ключові обмеження |
| --- | --- | --- |
| `issuers` | Бізнес-емітенти | `UNIQUE (user_id)` |
| `campaigns` | Кампанії та їх стан ([SRS-FUN-01](srs.md#srs-fun-01), [SRS-FUN-02](srs.md#srs-fun-02)) | `CHECK (target_amount_minor > 0 AND share_price_minor > 0)`; `CHECK (target_amount_minor % share_price_minor = 0)` |
| `contract_terms` | Умови контракту, 1:1 з кампанією | `CHECK`: для `FORWARD` обов'язкові `product_unit`, `product_quantity_milli`, `discount_bp`; для `REVENUE_SHARE` — `revenue_share_bp`, `return_cap_bp` |
| `work_stages` | Етапи робіт і частки траншів ([SRS-FUN-12](srs.md#srs-fun-12)) | `UNIQUE (campaign_id, seq)`; `CHECK (tranche_bp BETWEEN 1 AND 10000)`; сума `tranche_bp` кампанії = 10000 перевіряється тригером при переході в `FUNDRAISING` |
| `investments` | Інвестиції ([SRS-FUN-04](srs.md#srs-fun-04)) | `UNIQUE (investor_id, idempotency_key)`; `CHECK (amount_minor > 0 AND shares > 0)` |
| `campaign_transitions` | Аудиторський журнал переходів ([SRS-FUN-03](srs.md#srs-fun-03)) | Лише `INSERT` |
| `campaign_outbox` | Transactional Outbox | Публікація у Kafka процесом OutboxRelay |
| `processed_messages` | Idempotent Consumer подій Saga (IM-17) | PK `(consumer_group, message_id)` |

### 2.7.2. Ledger DB

Схему бази даних наведено на рисунку 2.9.

```mermaid
erDiagram
  ACCOUNTS ||--o{ POSTINGS : "рухи"
  JOURNAL_ENTRIES ||--|{ POSTINGS : "містить не менше 2"
  ACCOUNTS ||--o{ RESERVATIONS : "резервує"
  ACCOUNTS ||--o{ ESCROW_TRANCHES : "утримує"
  JOURNAL_ENTRIES |o--o| ESCROW_TRANCHES : "вивільняє"

  ACCOUNTS {
    uuid id PK
    uuid owner_id "sub користувача або id платформи"
    owner_type owner_type "INVESTOR, ISSUER, PLATFORM"
    account_type account_type "CASH, ESCROW, CLEARING, SHARES, RESERVED_CASH, RESERVED_SHARES"
    uuid instrument_id "NULL для грошових рахунків; для рахунків у частках"
    char currency "3, NULL для рахунків у частках"
    bigint balance_minor "матеріалізований залишок"
    timestamptz created_at
    int version "оптимістичне блокування"
  }
  JOURNAL_ENTRIES {
    uuid id PK
    entry_type entry_type "INVESTMENT, TRANCHE_RELEASE, TRADE_SETTLEMENT, PAYOUT, REFUND, RESERVATION, RESERVATION_RELEASE"
    uuid reference_id "investment, trade, payout, order"
    varchar idempotency_key UK "128"
    timestamptz created_at
  }
  POSTINGS {
    bigint id PK "identity"
    uuid entry_id FK
    uuid account_id FK
    bigint amount_minor "дебет більше 0, кредит менше 0, не 0"
    timestamptz created_at
  }
  ESCROW_TRANCHES {
    uuid id PK
    uuid campaign_id "логічне посилання на Campaign DB"
    uuid stage_id UK "логічне посилання на WORK_STAGES"
    uuid escrow_account_id FK
    bigint amount_minor
    tranche_status status "LOCKED, RELEASED, REFUNDED"
    uuid released_entry_id FK "NULL до вивільнення"
    timestamptz released_at
    int version
  }
  RESERVATIONS {
    uuid id PK
    uuid account_id FK
    uuid order_id UK "заявка Matching Engine"
    bigint amount "копійки для RESERVED_CASH, частки для RESERVED_SHARES"
    bigint consumed "використано розрахунками угод, IM-20"
    reservation_status status "ACTIVE, CONSUMED, RELEASED"
    timestamptz created_at
    timestamptz updated_at
    int version
  }
  SAGA_INSTANCES {
    uuid id PK
    varchar saga_type "64"
    uuid business_key UK "investment_id"
    varchar current_step "64"
    saga_status status "STARTED, AWAITING_PAYMENT, COMPENSATING, COMPENSATED, COMPLETED, REFUNDED"
    smallint attempts "кількість спроб платежу"
    timestamptz deadline_at
    jsonb payload "campaignId, investorId, amountMinor, shares, paymentId, paymentUrl, nextAttemptAt"
    timestamptz created_at
    timestamptz updated_at
    int version
  }
  PROCESSED_MESSAGES {
    varchar consumer_group PK "128"
    uuid message_id PK
    timestamptz processed_at
  }
  IDEMPOTENCY_KEYS {
    uuid principal_id PK
    varchar idempotency_key PK "64"
    varchar request_hash "64, SHA-256"
    smallint response_status
    jsonb response_body
    timestamptz created_at
    timestamptz expires_at "created_at плюс 24 год"
  }
  LEDGER_OUTBOX {
    uuid id PK
    varchar aggregate_type "64"
    uuid aggregate_id
    varchar event_type "128"
    jsonb payload
    varchar traceparent "55"
    timestamptz created_at
    timestamptz published_at
  }
```

Рисунок 2.9 – Схема Ledger DB

Призначення таблиць наведено в таблиці 2.34.

Таблиця 2.34 – Таблиці Ledger DB

| Таблиця | Призначення | Ключові обмеження |
| --- | --- | --- |
| `accounts` | Рахунки власників: гроші, ескроу, клірингові, частки, резерви | `UNIQUE (owner_id, account_type, currency, instrument_id) NULLS NOT DISTINCT`; `CHECK (balance_minor >= 0)` для всіх типів, крім `CLEARING`; рахунок ведеться або в частках інструмента (`instrument_id`, без `currency`; типи `SHARES`, `RESERVED_SHARES`, `CLEARING`), або у валюті (IM-16) |
| `journal_entries` | Заголовок бухгалтерської операції | `UNIQUE (idempotency_key)` — повторна операція відхиляється на рівні СУБД |
| `postings` | Проводки подвійного запису ([SRS-FUN-10](srs.md#srs-fun-10)) | `CHECK (amount_minor <> 0)`; відкладений тригер `CONSTRAINT TRIGGER ... DEFERRABLE INITIALLY DEFERRED` перевіряє `SUM(amount_minor) = 0` для кожного `entry_id` під час `COMMIT` ([SRS-NFR-REL-01](srs.md#srs-nfr-rel-01)) |
| `escrow_tranches` | Транші ескроу ([SRS-FUN-11](srs.md#srs-fun-11), [SRS-FUN-12](srs.md#srs-fun-12)) | `UNIQUE (stage_id)`; `released_entry_id IS NOT NULL` тоді й лише тоді, коли `status = 'RELEASED'` |
| `reservations` | Резерви під заявки ([SRS-FUN-14](srs.md#srs-fun-14)); `consumed` — частина резерву, використана розрахунками угод (IM-20) | `UNIQUE (order_id)`; `CHECK (amount > 0)`; `CHECK (consumed BETWEEN 0 AND amount)` |
| `saga_instances` | Стан оркестрованої Saga ([SRS-NFR-REL-03](srs.md#srs-nfr-rel-03)); `payload` містить дані інвестиції, платежу і час наступної спроби запиту платежу (IM-19) | `UNIQUE (business_key)` |
| `processed_messages` | Idempotent Consumer ([SRS-NFR-REL-02](srs.md#srs-nfr-rel-02)) | PK `(consumer_group, message_id)` |
| `idempotency_keys` | Відповіді на повторні HTTP-запити ([SRS-NFR-REL-07](srs.md#srs-nfr-rel-07)) | PK `(principal_id, idempotency_key)`; збіг ключа з іншим `request_hash` → HTTP 422 |
| `ledger_outbox` | Transactional Outbox | — |

Стовпець `accounts.balance_minor` є свідомою денормалізацією: залишок дублює `SUM(postings.amount_minor)` за рахунком, щоб перевірка достатності коштів виконувалася за O(1) з блокуванням рядка рахунку (`SELECT ... FOR UPDATE`). Залишок оновлюється в тій самій транзакції, що й проводки; розбіжність виявляється щоденною звіркою `balance_minor = SUM(amount_minor)`.

### 2.7.3. Matching Snapshot DB і Distribution DB

Схеми баз даних наведено на рисунку 2.10.

```mermaid
erDiagram
  ORDER_BOOK_SNAPSHOTS ||--o{ SNAPSHOT_ORDERS : "містить"
  ORDER_BOOK_SNAPSHOTS ||--o{ SNAPSHOT_KNOWN_ORDERS : "пам'ятає"
  DISTRIBUTIONS ||--|{ HOLDER_SNAPSHOTS : "фіксує реєстр"
  DISTRIBUTIONS ||--o{ PAYOUTS : "нараховує"
  HOLDER_SNAPSHOTS ||--|| PAYOUTS : "отримує"

  ORDER_BOOK_SNAPSHOTS {
    uuid id PK
    uuid instrument_id "логічне посилання на кампанію"
    varchar journal_topic "249, топік журналу команд"
    int journal_partition "розділ топіка orders.commands"
    bigint journal_offset "offset розділу orders.commands"
    bigint last_sequence "лічильник часу Price-Time Priority"
    timestamptz created_at
  }
  SNAPSHOT_ORDERS {
    uuid snapshot_id PK, FK
    uuid order_id PK
    uuid owner_id "для Self-Trade Prevention"
    side side "BUY, SELL"
    bigint price_minor "копійки"
    bigint quantity "початкова кількість"
    bigint remaining_quantity "більше 0, не більше quantity"
    bigint sequence "позиція в черзі рівня"
  }
  SNAPSHOT_KNOWN_ORDERS {
    uuid snapshot_id PK, FK
    uuid order_id PK
    uuid owner_id "для відповіді 404 на чуже скасування"
    timestamptz submitted_at "вікно дедуплікації 24 год"
  }
  DISTRIBUTIONS {
    uuid id PK
    uuid instrument_id
    bigint total_amount_minor "D, копійки, не менше 0"
    bigint total_shares "S"
    date record_date "дата фіксації реєстру"
    distribution_status status "PREPARED, PAYING, COMPLETED, FAILED"
    timestamptz created_at
    int version
  }
  HOLDER_SNAPSHOTS {
    uuid distribution_id PK, FK
    uuid holder_id PK
    bigint shares "s[i], більше 0"
  }
  PAYOUTS {
    uuid distribution_id PK, FK
    uuid holder_id PK, FK
    bigint amount_minor "pay[i]"
    bigint remainder_numerator "r[i] для аудиту округлення"
    varchar idempotency_key UK "128"
    payout_status status "PENDING, PAID, FAILED"
    timestamptz paid_at
  }
```

Рисунок 2.10 – Схеми Matching Snapshot DB і Distribution DB

- `order_book_snapshots`, `snapshot_orders`, `snapshot_known_orders` — узгоджений знімок усіх книг одного розділу журналу команд з offset останньої застосованої команди; відновлення: вибір найновішого знімка розділу з `journal_offset` меншим за зафіксовану позицію споживача, завантаження книг і дочитування розділу `orders.commands` з `journal_offset + 1` ([SRS-NFR-REL-04](srs.md#srs-nfr-rel-04)); `snapshot_known_orders` зберігає ідентифікатори заявок за останні 24 год для відхилення повторних заявок після перезапуску ([ADR-002](adr/0002-matching-journal-exactly-once.md)).
- `distributions`, `holder_snapshots`, `payouts` — реєстр власників на дату та виплати ([SRS-FUN-17](srs.md#srs-fun-17), [SRS-FUN-18](srs.md#srs-fun-18)); `CHECK`: сума `payouts.amount_minor` по `distribution_id` дорівнює `distributions.total_amount_minor` перевіряється перед переходом у `COMPLETED`. Під час реалізації (IM-22) до `distributions` додано `created_by` і `idempotency_key` (`UNIQUE (instrument_id, idempotency_key)`), а до бази — таблиці `campaigns` (емітент і стан кампанії з подій `CampaignStatusChanged`), `distribution_outbox` і `processed_messages`.

### 2.7.4. Структура ключів Redis

Ключі та їх призначення показано на рисунку 2.11.

```mermaid
classDiagram
  class CampaignRemaining {
    key: campaign:UUID:remaining
    type: String integer
    value: bigint залишок у копійках
    TTL: без обмеження до закриття кампанії
  }
  class InvestmentReservation {
    key: reservation:UUID
    type: Hash
    campaignId: uuid
    investorId: uuid
    amountMinor: bigint
    TTL: 900 с
  }
  class ReserveScript {
    Lua: атомарне DECRBY з перевіркою залишку
    повертає: 1 успіх, 0 нестача, -1 кампанію не знайдено
  }
  ReserveScript ..> CampaignRemaining : DECRBY
  ReserveScript ..> InvestmentReservation : HSET і EXPIRE
```

Рисунок 2.11 – Структура ключів Redis

Скрипт Lua виконується атомарно (Redis обробляє скрипт без переривання іншими командами), тому перевірка залишку і його зменшення не можуть бути розділені конкурентним запитом ([SRS-FUN-04](srs.md#srs-fun-04), [SRS-NFR-PERF-02](srs.md#srs-nfr-perf-02)). TTL ключа `reservation:{investmentId}` (900 с) дорівнює строку очікування платежу в Saga; після закінчення TTL процес звірки повертає неспожиту суму в `campaign:{id}:remaining`. Джерелом істини є Campaign DB: при перезапуску Redis значення `remaining` відновлюється як `target_amount_minor − SUM(amount_minor)` інвестицій у статусах `RESERVED`, `PAYMENT_PENDING`, `CONFIRMED`.

### 2.7.5. План індексування

Індекси наведено в таблиці 2.35.

Таблиця 2.35 – План індексування

| База | Індекс | Тип | Запит, який оптимізує |
| --- | --- | --- | --- |
| Campaign DB | `campaigns (status, funding_deadline)` | B-Tree | Вітрина активних кампаній, закриття за строком |
| Campaign DB | `investments (campaign_id, status)` | B-Tree | Звірка залишку кампанії, список інвестицій |
| Campaign DB | `investments (investor_id, created_at DESC)` | B-Tree | Інвестиції користувача з пагінацією |
| Campaign DB | `campaign_outbox (created_at) WHERE published_at IS NULL` | Частковий B-Tree | Вибірка неопублікованих подій OutboxRelay |
| Campaign DB | `campaign_transitions (campaign_id, occurred_at)` | B-Tree | Аудиторський журнал кампанії |
| Ledger DB | `postings (account_id, id)` | B-Tree | Виписка рахунку, звірка залишку |
| Ledger DB | `postings (entry_id)` | B-Tree | Перевірка інваріанта операції |
| Ledger DB | `journal_entries (reference_id)` | B-Tree | Пошук операцій за інвестицією чи угодою |
| Ledger DB | `reservations (account_id) WHERE status = 'ACTIVE'` | Частковий B-Tree | Сума активних резервів рахунку |
| Ledger DB | `saga_instances (deadline_at) WHERE status IN ('STARTED', 'AWAITING_PAYMENT')` | Частковий B-Tree | Пошук Saga з простроченим строком |
| Ledger DB | `idempotency_keys (expires_at)` | BRIN | Видалення ключів, старших за 24 год |
| Ledger DB | `ledger_outbox (created_at) WHERE published_at IS NULL` | Частковий B-Tree | OutboxRelay |
| Distribution DB | `payouts (status) WHERE status = 'PENDING'` | Частковий B-Tree | Повторна обробка невиконаних виплат |

Для `postings`, `journal_entries` і `campaign_transitions` передбачено декларативне секціонування за місяцем (`PARTITION BY RANGE (created_at)`, первинний ключ `(id, created_at)`) після досягнення 10 млн рядків, що обмежує розмір індексів і прискорює архівування.

### 2.7.6. Scoring DB і Portfolio DB

Схеми додано під час реалізації (IM-21).

Схеми баз даних наведено на рисунку 2.12.

```mermaid
erDiagram
  CAMPAIGNS ||--o| SCORING_PROFILES : "дані скорингу"
  SCORING_PROFILES ||--o| ASSESSMENTS : "збережена оцінка"

  CAMPAIGNS {
    uuid campaign_id PK "з події CampaignStatusChanged"
    varchar status "32"
    varchar title "200"
    bigint share_price_minor
    timestamptz updated_at
  }
  SCORING_PROFILES {
    uuid campaign_id PK
    date founded_on
    bigint annual_revenue_minor
    varchar industry_code "16, КВЕД"
    varchar region_code "8, ISO 3166-2"
    int target_return_bp
    int return_cap_bp
    timestamptz updated_at
    int version
  }
  ASSESSMENTS {
    uuid campaign_id PK, FK
    int score
    char rating_class "A, B, C, D"
    jsonb factor_scores
    int scenarios
    int expected_return_bp
    int loss_probability_bp
    int value_at_risk_95_bp
    int adverse_weather_probability_bp
    int mined_area_share_bp
    int distance_to_combat_zone_km
    timestamptz computed_at
  }
  RISK_PROFILES {
    uuid investor_id PK "sub користувача"
    risk_profile profile "CONSERVATIVE, MODERATE, AGGRESSIVE"
    smallint score "5..15"
    jsonb answers
    int questionnaire_version
    timestamptz answered_at
    int version
  }
```

Рисунок 2.12 – Схеми Scoring DB і Portfolio DB

Призначення таблиць наведено в таблиці 2.36.

Таблиця 2.36 – Таблиці Scoring DB і Portfolio DB

| Таблиця | База | Призначення | Ключові обмеження |
| --- | --- | --- | --- |
| `campaigns` | Scoring DB | Стан, назва і ціна частки кампанії з подій `CampaignStatusChanged`; потрібні для переліку кампаній, що збирають кошти | `CHECK (share_price_minor > 0)`; індекс за `status` |
| `scoring_profiles` | Scoring DB | Перевірені адміністратором дані бізнесу й умови контракту ([SRS-FUN-06](srs.md#srs-fun-06)) | `CHECK` діапазонів `target_return_bp` і `return_cap_bp` |
| `assessments` | Scoring DB | Збережена оцінка (кеш) рейтингу і моделювання ([SRS-FUN-07](srs.md#srs-fun-07)) | `CHECK (rating_class IN ('A', 'B', 'C', 'D'))` |
| `processed_messages` | Scoring DB | Idempotent Consumer подій кампаній ([SRS-NFR-REL-02](srs.md#srs-nfr-rel-02)) | PK `(consumer_group, message_id)` |
| `risk_profiles` | Portfolio DB | Профіль ризику інвестора ([SRS-FUN-08](srs.md#srs-fun-08)) | `CHECK (score BETWEEN 5 AND 15)` |

## 2.8. Інтеграційний аудит та висновок про готовність архітектури до реалізації

Проведено перехресну звірку схем даних (2.7), контрактів API (2.5), сценаріїв прецедентів і алгоритмів (2.6). Під час першої звірки виявлено та усунено розбіжності IM-1–IM-5; під час специфікації прецедентів і топології маршрутів — IM-6–IM-9; під час реалізації (Розділ 3) — IM-10–IM-28.

Результати звірки наведено в таблиці 2.37.

Таблиця 2.37 – Результати інтеграційного аудиту

| Код | Розбіжність | Артефакти | Виправлення |
| --- | --- | --- | --- |
| IM-1 | Опис `createInvestment` декларував статус `PAYMENT_PENDING` у відповіді `201`, тоді як алгоритм 2.6.5 створює інвестицію в статусі `RESERVED` | API ↔ алгоритм | Опис операції виправлено на `RESERVED` |
| IM-2 | Поля `campaigns.status`, `investments.status`, `saga_instances.status` позначені як `ENUM` без переліку значень; статуси алгоритму 2.6.5 (`STARTED`, `AWAITING_PAYMENT`, `COMPENSATING`, `COMPENSATED`, `COMPLETED`) не відображені в схемі | БД ↔ алгоритм ↔ API | Перелічено значення всіх ENUM; значення `investment_status` збігаються з `InvestmentStatus` в API; у кроці 5 алгоритму додано `saga.status := STARTED` |
| IM-3 | Поле `amountMinor` резерву використовувалося і для копійок (BUY), і для кількості часток (SELL) | API ↔ БД | Поле перейменовано на `amount` в API та БД; одиниця визначається типом рахунку |
| IM-4 | Алгоритм 2.6.5 проводить кошти через рахунок `CLEARING`, якого немає серед значень `account_type` | алгоритм ↔ БД | `CLEARING` додано до `account_type` |
| IM-5 | Алгоритм 2.6.4 використовує `Q[k][j].ownerId` і порядок у черзі, а алгоритм 2.6.6 — реєстр `H[i]`, `s[i]`, але Matching Snapshot DB і Distribution DB не були змодельовані | алгоритми ↔ БД | Додано ERD 2.7.3 з `snapshot_orders.owner_id`, `sequence`, `holder_snapshots.shares`, `payouts.remainder_numerator` |
| IM-6 | Діаграма C4 рівня 2 містить вебхуки платіжного провайдера через API Gateway, але в контракті ендпоінта не було | C4 ↔ API | Додано `POST /api/v1/webhooks/payments` з підписом HMAC-SHA256 (API-REQ-07) |
| IM-7 | Крок 5 алгоритму 2.6.5 створював `investments` і `saga_instances` однією транзакцією, хоча таблиці належать різним базам (Campaign DB і Ledger DB) | алгоритм ↔ БД | Транзакцію розділено: Campaign DB — інвестиція й outbox; Ledger DB — Saga за подією `InvestmentReserved` |
| IM-8 | Сценарій UC-01 вимагав переходу інвестора на сторінку оплати, але ні API, ні схема даних не містили адреси оплати | UC ↔ API ↔ БД | Додано `Investment.paymentUrl` в API і `investments.payment_url` у Campaign DB |
| IM-9 | При надходженні оплати після строку `τ` алгоритм 2.6.5 компенсував резерв, а списані кошти залишалися в провайдера | UC ↔ алгоритм ↔ БД | Додано запит статусу платежу на дедлайні, автоматичне повернення коштів (крок 10) і статус `REFUNDED` у `saga_status` |
| IM-10 | Self-Trade Prevention в алгоритмі 2.6.4 пропускала заявку того самого власника і ставила залишок вхідної заявки в книгу, через що книга могла стати схрещеною (`best_bid ≥ best_ask`) між заявками одного власника; це суперечило інваріанту рушія і стакану API-WS-01 | алгоритм ↔ інваріанти рушія | Під час реалізації рушія (віха M4.2) змінено режим Self-Trade Prevention: зведення припиняється, а залишок вхідної заявки скасовується (`stp := true`, крок 5); додано причину скасування `SELF_TRADE_PREVENTION` |
| IM-11 | Знімок книги (2.7.3) містив лише активні заявки й offset без розділу та топіка журналу: після перезапуску губилися ідентифікатори виконаних заявок (повтор з тим самим `Idempotency-Key` приймався як нова заявка), початкова кількість заявки (результат скасування після відновлення відрізнявся) і не було відомо, з якого розділу дочитувати журнал; знімки різних журналів в одній базі могли бути відновлені помилково | БД ↔ алгоритм ↔ UC-02 (EF-02D) | Під час реалізації віхи M4.3 додано `journal_topic`, `journal_partition`, `snapshot_orders.quantity` і таблицю `snapshot_known_orders` з вікном 24 год; знімок робиться для всіх книг розділу одночасно ([ADR-002](adr/0002-matching-journal-exactly-once.md)) |
| IM-12 | Для ринкової заявки на купівлю контракт не передавав ціну, тому сума резерву `amount = ціна × кількість` для `POST /internal/v1/reservations` була невизначеною (SRS-FUN-14) | API ↔ алгоритм ↔ SRS-FUN-14 | Під час реалізації віхи M4.4 поле `priceMinor` для `MARKET BUY` стало обов'язковою граничною ціною захисту: вона визначає резерв, а алгоритм 2.6.4 не виконує угод гірше за неї (крок 3.1); залишок скасовується, різниця ціни повертається під час розрахунку (UC-02, крок 7) |
| IM-13 | Операції з ідентифікатором у шляху (`getInvestment`, `cancelOrder`, `releaseReservation`) не мали відповіді 400, хоча некоректний UUID у шляху повинен повертати 400 у форматі Problem Details ([SRS-NFR-SEC-05](srs.md#srs-nfr-sec-05)) | API ↔ SRS-NFR-SEC-05 | Виявлено контрактним тестом віхи M4.4; відповідь `400` додано в `openapi.yaml` і таблицю 2.5.1 |
| IM-14 | Бальна модель і моделювання Монте-Карло були визначені лише на рівні підходу (1.2): не було шкал факторів, ваг, класів рейтингу, законів розподілу обсягу й ціни та способу обчислення VaR | 1.2 ↔ SRS-FUN-06, SRS-FUN-07 ↔ реалізація | Під час реалізації віхи M4.6 додано підрозділ 2.6.7 з параметрами за замовчуванням; параметри задаються конфігурацією і підлягають калібруванню |
| IM-15 | EF-01A описував затримки повторів платежу 2, 4, 8 с, тоді як алгоритм 2.6.5 після третьої невдалої спроби переходить до компенсації, тому затримка 8 с не впливає на результат | UC-01 ↔ алгоритм 2.6.5 | Компенсація виконується одразу після третьої невдалої спроби; EF-01A виправлено (затримки 2 і 4 с) |
| IM-16 | Схема Ledger DB не мала рахунку-джерела для випуску часток: усі рахунки, крім `CLEARING`, не можуть мати від'ємного залишку, а `CLEARING` вимагав валюту, тому частки неможливо було зарахувати інвестору парою проводок; інваріант «сума проводок = 0» не розрізняв копійки й частки | БД ↔ SRS-FUN-10 ↔ UC-01 | Під час реалізації віхи M5.1 рахунок `CLEARING` дозволено вести в частках інструмента (`instrument_id` без `currency`): його від'ємний залишок дорівнює кількості випущених часток; доменна модель перевіряє суму проводок окремо для копійок і для часток |
| IM-17 | Campaign Service споживає події Saga (`InvestmentFailed` повертає суму в залишок кампанії), але Campaign DB не мала таблиці `processed_messages`: повторна доставка події двічі повертала б суму. Крім того, контракт не містить операцій створення кампанії і зміни її стану (SRS-FUN-01, SRS-FUN-02), які потрібні вебінтерфейсу (M6.1) | БД ↔ SRS-NFR-REL-02; API ↔ SRS-FUN-01, SRS-FUN-02 | Під час реалізації віхи M5.2 таблицю `processed_messages` додано до Campaign DB. Створення кампанії і переходи стану реалізовано в прикладному сервісі з аудиторським журналом; REST-операції для них потребують доповнення `openapi.yaml` і погодження (відкрите питання до віхи M6.1) |
| IM-18 | UC-01 і алгоритм 2.6.5 проводили інвестицію лише грошима (`ESCROW +a`, `CLEARING −a`), але не зараховували інвестору частки; без рахунку `SHARES` інвестор не може продати частки на вторинному ринку (UC-02, SRS-FUN-14) | UC-01 ↔ 2.6.5 ↔ UC-02 ↔ БД | Під час реалізації віхи M5.3 проводка інвестиції доповнена випуском часток: `SHARES` інвестора `+n`, кліринговий рахунок у частках кампанії `−n` (IM-16), де `n = a / share_price`; усі чотири проводки входять в одну операцію `INVESTMENT` |
| IM-19 | Проєкт не визначав, де зберігаються дані, потрібні Saga після перезапуску (інвестор, кількість часток, адреса оплати, час наступної спроби), і як позначається «ручна перевірка» за розбіжності суми вебхука (2.4.5): у `saga_status` такого стану немає | 2.4.5 ↔ 2.6.5 ↔ БД | Під час реалізації віхи M5.3 ці дані записуються в `saga_instances.payload`; ручна перевірка позначається кроком `current_step = 'MANUAL_REVIEW'` без зміни `status`, і планувальник дедлайнів таку Saga пропускає |
| IM-20 | Звільнення залишку резерву за викликом `DELETE` від рушія не впорядковане з розрахунком угод: якщо `DELETE` надходить раніше, ніж Ledger розрахує угоди заявки, для розрахунку не залишається резерву. Подія `TradeExecuted` не містила лімітної ціни покупця, тому повернення різниці ціни для кожної угоди (UC-02, крок 7) було неможливим; схема `reservations` не зберігала використану частину резерву | UC-02 ↔ API-INT-02 ↔ БД | Під час реалізації віхи M5.4 Ledger звільняє залишок резерву за подіями `OrderCancelled` і `OrderRejected` з `matching.events` у порядку журналу рушія; у `TradeExecuted` додано `buyPriceMinor`, у `reservations` — стовпець `consumed` ([ADR-003](adr/0003-reservation-release-from-event-stream.md)) |
| IM-21 | Для Scoring Service і Portfolio Service (C4, рівень 2) не було операцій у контракті й карті маршрутів 2.5.1, схем Scoring DB і Portfolio DB, джерела даних про бізнес для скорингу, питань опитувальника, правила визначення профілю і алгоритму розподілу суми ([SRS-FUN-06](srs.md#srs-fun-06)–[SRS-FUN-09](srs.md#srs-fun-09)); параметри моделювання 2.6.7 не мали значень за замовчуванням | C4 ↔ API ↔ БД ↔ SRS-FUN-06–09 | Під час реалізації віхи M5.5 додано операції API-REQ-08–API-REQ-12 і API-INT-03, підрозділи 2.6.8 і 2.7.6, параметри моделювання за замовчуванням у 2.6.7. Дані бізнесу вносить адміністратор у Scoring Service; стан і ціну частки кампанії Scoring Service отримує з події `CampaignStatusChanged`, до якої додано `title` і `sharePriceMinor`. Значення опитувальника і порогів профілів — пропозиції прототипу, що потребують погодження |
| IM-22 | Для прецедента «Розподілити прибуток» і Notification Service бракувало: операцій ініціювання й перегляду розподілу; джерела реєстру власників на дату (частки обліковує Ledger); способу перевірити, що розподіл ініціює емітент кампанії; суми траншу в події `StageApproved` (Ledger не міг визначити суму і останній транш); адрес одержувачів листів (події містять лише ідентифікатори користувачів) | UC «Розподілити прибуток» ↔ API ↔ DF-3 ↔ SRS-FUN-12, SRS-FUN-17–19 | Під час реалізації віхи M5.6 додано API-REQ-13, API-REQ-14 і API-INT-04; реєстр будується з проводок рахунків `SHARES` і `RESERVED_SHARES`, створених до кінця дати фіксації; `CampaignStatusChanged` містить `issuerUserId`, а `StageApproved` — `issuerUserId` і накопичену частку `cumulativeTrancheBp`, за якою транш дорівнює `⌊зібрано × cumulativeTrancheBp / 10000⌋ − уже вивільнено`. Адреса листа поки формується за шаблоном з ідентифікатора користувача; отримання адрес із Keycloak заплановано на віху M5.7 |
| IM-23 | Проєкт контуру безпеки не визначав: аудиторію токена для API Gateway; як у Keycloak зробити TOTP обов'язковим лише для трьох ролей; як розділити ліміти 100 і 20 запитів/с, якщо ключ лічильника RequestRateLimiter у Redis не містить маршруту; origin Web UI для локального запуску; доступ Notification Service до адрес користувачів (Keycloak 26.8 приймає виклики Admin REST API лише з токеном, що має scope `kc-admin-api`) | 2.4.2 ↔ 2.4.6 ↔ 2.5.1 ↔ 2.5.3 ↔ SRS-FUN-19, SRS-FUN-20, SRS-NFR-SEC-04 | Під час реалізації віхи M5.7 токен Web UI отримує аудиторії `api-gateway` і всіх сервісів, токен сервісного клієнта — лише аудиторію сервісу, який він викликає; ролі `issuer`, `verifier`, `admin` є складеними й містять роль `otp-required`, за якою умовний підпотік браузерного входу вимагає TOTP; ліміт заявок рахується за окремим ключем `orders:{sub}`, загальний — за ключем `user:{sub}`, неавтентифіковані запити — за `ip:{адреса}`; до дозволених origin додано `http://localhost:5173`; клієнт `notification-service` має роль `view-users` клієнта `realm-management` і scope `kc-admin-api`, тому адреса листа береться з Keycloak, а не за шаблоном (закриває обмеження IM-22) |
| IM-24 | Для прецедентів «Створити кампанію», «Модерувати кампанію» і подання етапу робіт на перевірку не було операцій API: вимоги [SRS-FUN-01](srs.md#srs-fun-01)–[SRS-FUN-03](srs.md#srs-fun-03) реалізовано лише в доменному шарі Campaign Service, а вебінтерфейс (віха M6.1) не мав звідки отримати список і картку кампанії; не було визначено, хто переводить етап у стан `SUBMITTED` | C4 L2 ↔ 2.5.1 ↔ 2.6 ↔ 2.7.2 ↔ SRS-FUN-01–03, SRS-FUN-12 | Під час реалізації віхи M6.1 додано API-REQ-15–API-REQ-19: емітент створює кампанію в стані `DRAFT` з умовами контракту, профілем емітента і планом етапів (сума траншів 10 000 б. п., верифікатор не може бути емітентом); адміністратор переводить кампанію між станами за скінченним автоматом; усі ролі бачать список і картку кампаній, крім чужих чернеток; емітент подає етап на перевірку, коли кампанія в стані `ESCROW` або `STAGES_IN_PROGRESS`. Ідентифікатор інструмента вторинного ринку дорівнює ідентифікатору кампанії |
| IM-25 | За 2.4.3 NetworkPolicy мала дозволяти трафік до `/internal/v1/reservations` лише від подів Matching Engine Service. NetworkPolicy Kubernetes фільтрує трафік за подами й портами, а не за шляхами HTTP; крім того, той самий порт Ledger & Escrow Service приймає API-INT-04 від Distribution Service і вебхук платіжного провайдера від API Gateway | 2.4.3 ↔ 2.5.1 ↔ 2.5.3 ↔ Helm-чарт | Під час реалізації віхи M6.4 NetworkPolicy для Ledger & Escrow Service дозволяє вхідні з'єднання лише від Matching Engine Service, Distribution Service і API Gateway; решта подів простору імен відхиляється політикою за замовчуванням. Розмежування внутрішніх шляхів забезпечують роль `service` у токені й відповідь 404 на `/internal/**` в API Gateway |
| IM-26 | Проєкт спостережуваності не визначав: чи продовжує API Gateway `traceparent`, отриманий від зовнішнього клієнта; як зберегти один trace UC-01, якщо платіж у провайдера запитує планувальник Saga, а підтвердження надходить вебхуком; з якого джерела Alertmanager отримує кількість відповідей 403 і 404 для одного `sub` (2.4.8) | 2.4.1 (B1) ↔ 2.4.8 ↔ 2.5.2 (DF-1) ↔ 2.7 (`saga_instances.payload`) ↔ SRS-NFR-OBS-01, SRS-NFR-OBS-02 | Під час реалізації віхи M6.5 API Gateway продовжує trace коректного вхідного `traceparent` (так вебхук імітатора провайдера лишається в trace UC-01), а без нього починає новий; ідентифікатор трасування повертається в полі `traceId` відповідей про помилки. Outbox зберігає `traceparent` запиту в стовпці `traceparent`, а `OutboxRelay` публікує подію в span, дочірньому до цього контексту. Saga інвестування зберігає `traceparent` у `payload` і продовжує trace під час запиту платежу; імітатор провайдера передає його у вебхуку. Кількість відповідей 403 і 404 на ендпоінтах з ідентифікаторами рахує API Gateway метрикою `gateway_security_denials_total` з міткою `sub`, а логи з `trace_id` зберігаються в Loki |
| IM-27 | Відповіді з даними кампанії не містили відомостей про бізнес (назва, регіон, вид діяльності), а оцінка кампанії — вихідних даних про ризики регіону, тому інвестор бачив лише клас рейтингу без пояснення воєнного ризику. Код регіону в 2.7.6 визначено за ISO 3166-2, але фікстури й тести використовували коди `UA-73` і `UA-80`, яких у цьому стандарті немає, а дані про ризики були лише для шести регіонів | API-REQ-09, API-REQ-16, API-REQ-17 ↔ 2.7.6 ↔ SRS-FUN-06 | Під час реалізації віхи M6.6 до `CampaignSummary` і `CampaignDetails` додано `issuer`, до `CampaignAssessment` — необов'язкове поле `regionRisk`; значення зберігаються в `assessments` (міграція `V2`). Коди регіонів приведено до ISO 3166-2, фікстури містять умовні значення для 25 регіонів |
| IM-28 | API Gateway відхиляв з кодом 403 підключення до API-WS-01 зі сторінки вебінтерфейсу: Spring Cloud Gateway перевіряє заголовок `Origin` рукостискання WebSocket і за замовчуванням приймає лише власну адресу. Попередні перевірки підключалися без заголовка `Origin` або безпосередньо до рушія | 2.4.6 ↔ API-WS-01 ↔ 2.5.3 | Під час реалізації віхи M6.6 перелік дозволених адрес вебінтерфейсу (`WEB_UI_ORIGINS`) застосовано і до рукостискання WebSocket; інтеграційний тест перевіряє дозволену й сторонню адреси |
