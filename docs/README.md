# Документація кваліфікаційного проєкту

[![Docs Quality Gate](https://github.com/Mysire1/F2-diploma-project/actions/workflows/docs-linter.yml/badge.svg)](https://github.com/Mysire1/F2-diploma-project/actions/workflows/docs-linter.yml)

**Тема:** Мікросервісна система краудінвестингу та форвардних контрактів для малого бізнесу з біржовим рушієм зведення заявок

## Зміст пояснювальної записки

| Файл | Розділ |
| --- | --- |
| [0_abbreviations.md](0_abbreviations.md) | Перелік умовних позначень |
| [0_intro.md](0_intro.md) | Вступ: актуальність, об'єкт, предмет, мета, завдання |
| [1_analysis.md](1_analysis.md) | Розділ 1. Аналіз предметної області та постановка задачі дослідження |
| [2_design.md](2_design.md) | Розділ 2. Обґрунтування архітектурних рішень та проєктування системи: архітектурний стиль і патерни, C4 Model (рівні 1–3), Application Security, контракти й топологія API, Use Cases, алгоритми, моделі даних (ERD), інтеграційний аудит |
| [3_implementation.md](3_implementation.md) | Розділ 3. Реалізація, тестування та розгортання |
| [4_conclusions.md](4_conclusions.md) | Висновки |
| [5_references.md](5_references.md) | Список використаних джерел |
| [proposal.md](proposal.md) | Пропозиція теми (Thesis Proposal) |

## Інженерні артефакти

| Артефакт | Опис |
| --- | --- |
| [srs.md](srs.md) | Специфікація вимог за ISO/IEC/IEEE 29148: SRS-FUN-01–SRS-FUN-20, нефункціональні вимоги, критерії верифікації, глосарій |
| [adr/](adr/) | Architecture Decision Records |
| [api/openapi.yaml](api/openapi.yaml) | Контракти API у форматі OpenAPI 3.0.3: інвестиції (з пагінацією), етапи, заявки, вебхуки платежів, внутрішнє резервування |
| [png/use_case_diagram.png](png/use_case_diagram.png) | Діаграма прецедентів (StarUML) |
| [adr/0001-choice-of-technology.md](adr/0001-choice-of-technology.md) | ADR-001: Apache Kafka як брокер доменних подій і журнал команд рушія (Approved) |
| [adr/0002-matching-journal-exactly-once.md](adr/0002-matching-journal-exactly-once.md) | ADR-002: транзакції Kafka (exactly-once) для журналу команд рушія, знімки на рівні розділу (Approved) |
| [adr/0003-reservation-release-from-event-stream.md](adr/0003-reservation-release-from-event-stream.md) | ADR-003: звільнення залишку резерву Ledger за подіями рушія в порядку журналу (Proposed) |
| [adr/0004-spring-boot-4-migration.md](adr/0004-spring-boot-4-migration.md) | ADR-004: перехід на Spring Boot 4.2, Spring Cloud 2026.0 і Kafka 4 (Proposed) |
| [publication/theses.md](publication/theses.md) | Тези доповіді (чернетка до вибору конференції) |
| [defense/demo-script.md](defense/demo-script.md) | Сценарій демонстрації на 5–7 хв |
| [defense/qa.md](defense/qa.md) | Імовірні запитання комісії |
| [ROADMAP.md](ROADMAP.md) | План реалізації етапів 4–9: віхи M4.1–M9.3 (зокрема M6.6) з критеріями готовності |
| [WRITING_GUIDE.md](WRITING_GUIDE.md) | Правила тексту пояснювальної записки |

## Зведений документ пояснювальної записки

Зведений документ Розділу 1 (Google Docs, доступ для коментування): [F2_Diploma_Chapter1_Сможевських](https://docs.google.com/document/d/1NTzoKDwhbMKrd4k_4j15I7UXwohfKKIXu6U3mUsPsLU/edit?usp=sharing)

Повний документ збирає скрипт `tools/build_thesis.sh` (потрібен лише Docker і Python 3); результат – `build/thesis/F2_Diploma_Сможевських.docx`. Після відкриття у Word слід оновити поле змісту (F9) і додати титульний аркуш за шаблоном кафедри.

## Контроль якості документації

Кожен Pull Request у `main`, що змінює `docs/`, перевіряється конвеєром [Docs Quality Gate](../.github/workflows/docs-linter.yml): `markdownlint-cli2` з правилами [.markdownlint.json](../.markdownlint.json). Локальна перевірка: `npx markdownlint-cli2@0.23.3 "docs/**/*.md"`.

## Нефункціональні вимоги (зведена матриця)

Повна специфікація — у [srs.md](srs.md), розділ 3.

| Код | Вимога | Цільова метрика |
| --- | --- | --- |
| [SRS-NFR-PERF-01](srs.md#srs-nfr-perf-01) | Затримка ендпоінта інвестування | p95 ≤ 200 мс, p99 ≤ 500 мс при 500 RPS |
| [SRS-NFR-PERF-02](srs.md#srs-nfr-perf-02) | Пікове навантаження на кампанію | 10 000 запитів за 60 с, 0 перепідписок |
| [SRS-NFR-PERF-03](srs.md#srs-nfr-perf-03) | Продуктивність рушія зведення заявок | ≥ 100 000 заявок/с, p99 ≤ 1 мс |
| [SRS-NFR-REL-01](srs.md#srs-nfr-rel-01) | Цілісність обліку коштів | Сума всіх проводок = 0 |
| [SRS-NFR-REL-02](srs.md#srs-nfr-rel-02) | Ідемпотентність обробки повідомлень | 0 дублікатів операцій |
| [SRS-NFR-REL-03](srs.md#srs-nfr-rel-03) | Відновлення після збою сервісу | Узгоджений стан ≤ 30 с |
| [SRS-NFR-SEC-01](srs.md#srs-nfr-sec-01) | Автентифікація | OAuth 2.0 / OIDC, JWT RS256, ≤ 5 хв |
| [SRS-NFR-SEC-06](srs.md#srs-nfr-sec-06) | Безпека конвеєра | Gitleaks, Trivy, OWASP Dependency-Check |

## Календарний план

| № з/п | Назва етапу кваліфікаційної роботи | Термін виконання етапів проєкту | Примітка / Статус виконання |
| --- | --- | --- | --- |
| 1 | Аналіз аналогів і формування вимог до системи | 01.10.2026 – 31.10.2026 | Done |
| 2 | Обґрунтування технологічного стеку та архітектурних патернів | 01.11.2026 – 15.11.2026 | Done |
| 3 | Проєктування архітектури (C4 Model, UML), моделі даних і контрактів API | 16.11.2026 – 31.12.2026 | Done |
| 4 | Реалізація біржового рушія та алгоритмів критичних вузлів | 01.01.2027 – 31.01.2027 | Done |
| 5 | Реалізація базових мікросервісів та механізмів узгодженості | 01.02.2027 – 28.02.2027 | Done |
| 6 | Розробка вебінтерфейсу, CI/CD-конвеєра та розгортання в Kubernetes | 01.03.2027 – 31.03.2027 | Done |
| 7 | Інструментальний аудит: тестування, навантажувальні експерименти, статичний аналіз | 01.04.2027 – 20.04.2027 | Done |
| 8 | Апробація результатів: тези доповіді або наукова стаття | 21.04.2027 – 30.04.2027 | In Progress |
| 9 | Оформлення пояснювальної записки, нормоконтроль та передзахист | 01.05.2027 – 31.05.2027 | In Progress |
