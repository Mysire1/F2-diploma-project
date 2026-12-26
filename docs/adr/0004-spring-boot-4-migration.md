# ADR-004: Перехід на Spring Boot 4.2 для проходження перевірок ланцюжка постачання

| Поле | Значення |
| --- | --- |
| Статус | Proposed (Запропоновано; перехід погоджено студентом 25.12.2026) |
| Дата | 25.12.2026 |
| Автор | Сможевських К. С. |
| Пов'язані вимоги | [SRS-NFR-SEC-06](../srs.md#srs-nfr-sec-06), [SRS-NFR-QUAL-01](../srs.md#srs-nfr-qual-01) |
| Пов'язані рішення | [ADR-001](0001-choice-of-technology.md) |

## Context

Віха M6.3 вводить у конвеєр CI блокуючі перевірки: Trivy зупиняє злиття за вразливості рівня Critical в образі, OWASP Dependency-Check — за залежності з CVSS ≥ 9,0 (2.4.9). Сервіси були зібрані на Spring Boot 3.5.16. Сканування образів Trivy 0.77.0 знайшло критичні вразливості в трьох залежностях:

- `tomcat-embed-core` 10.1.55 — шість CVE, виправлених у 10.1.56–10.1.62;
- `spring-webmvc` 6.2.19 — CVE-2026-47884, CVE-2026-47890, CVE-2026-59313, виправлені лише в Spring Framework 7.0.9;
- `kafka-clients` 3.9.2 — CVE-2026-111108, CVE-2026-111115, виправлені лише в Apache Kafka 4.2.2 і 4.3.2.

Гілка Spring Boot 3.5 не отримує оновлень Spring Framework 7 і Kafka 4, тому дві останні залежності в межах цієї гілки виправити не можна.

## Alternatives

### A. Залишитися на Spring Boot 3.5 і прийняти ризик

Перевизначити версію Tomcat, а дві інші вразливості занести до списку винятків Trivy з обґрунтуванням: `XsltView` і Server-Sent Events у сервісах не використовуються, брокер Kafka внутрішній.

- **Переваги:** код сервісів не змінюється.
- **Обмеження:** гейт пропускає відомі критичні вразливості; список винятків треба переглядати, а нові CVE в гілці 3.5 виправлятися не будуть.

### B. Перейти на Spring Boot 4.2, Spring Cloud 2026.0 і Kafka 4

- **Переваги:** усі знайдені вразливості виправлено без винятків; стек відповідає підтримуваним версіям.
- **Обмеження:** міграція всіх сервісів: Jackson 3 замість Jackson 2, модульні стартери Spring Boot, нові пакети тестових анотацій, Testcontainers 2.

### C. Вимкнути блокування гейтів до міграції

- **Обмеження:** суперечить [SRS-NFR-SEC-06](../srs.md#srs-nfr-sec-06), за якою конвеєр блокує злиття.

## Decision

Обрано варіант B. Версії зафіксовано в `gradle/libs.versions.toml`:

- Spring Boot 4.2.1;
- Spring Cloud 2026.0.1 (Spring Cloud Gateway 5.1.1);
- Resilience4j 2.4.0 (`resilience4j-spring-boot4`);
- JUnit 6.1.3.

Через BOM Spring Boot підтягуються Spring Framework 7.1.1, Kafka 4.4.0, Tomcat 11.0.30, Jackson 3.1.9, Flyway 12.11.0 і Testcontainers 2.0.5.

Зміни в коді:

- пакети `com.fasterxml.jackson.databind` замінено на `tools.jackson.databind`, а `JsonProcessingException` — на `JacksonException`;
- залежності сервісів переведено на модульні стартери Spring Boot 4: `webmvc`, `kafka`, `flyway`, `security-oauth2-resource-server`, `security-oauth2-client`;
- оновлено пакети класів Spring Boot (`KafkaProperties`, `Health`, `ErrorWebExceptionHandler`, `WebMvcTest`) і контейнерів Testcontainers;
- коди 413 і 422 позначаються константами `CONTENT_TOO_LARGE` і `UNPROCESSABLE_CONTENT` (RFC 9110).

У вебінтерфейсі для Alpine-пакетів образу `nginx-unprivileged` під час збирання виконується `apk upgrade`.

## Consequences

- Після переходу Trivy не знаходить вразливостей рівня Critical з доступним виправленням у жодному з десяти образів; усі тести проходять без змін у перевірках.
- Інтеграційні тести використовують `TestRestTemplate` з анотацією `@AutoConfigureTestRestTemplate`. У Spring Boot 4.2 цей клас позначено застарілим, тому тести слід перевести на `RestTestClient` до видалення класу.
- Наступні оновлення в межах гілок 4.2 і 2026.0 виконуються зміною версії в каталозі.
