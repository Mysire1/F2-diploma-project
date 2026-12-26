# Статичний аналіз (M7.5, SRS-NFR-QUAL-01, SRS-NFR-SEC-06)

- Дата: 2026-12-26. Apple M4, Docker Desktop 29.1.3, JDK 21.0.9.
- SonarQube Community 26.12.0.136340 локально в Docker: `python3 tools/sonar_local.py <каталог>`; профіль Java «Sonar way core» (263 правила), Quality Gate «Sonar way». Вебінтерфейс і тести на TypeScript з аналізу виключено.
- `sonarqube.json` – показники й знахідки другого аналізу. Перший аналіз (базовий) знайшов 12 порушень: 1 дефект, 3 зауваження до коду, 8 знахідок безпеки. Умови «Sonar way» стосуються лише нового коду, тому їх обчислено під час другого аналізу відносно першого.
- `coverage.csv` – покриття рядків JaCoCo; `domain_*` – пакети `domain` і модуль `matching-core`.
- `trivy.csv` – Trivy 0.77.0, усі рівні, образи після оновлення `snappy-java` до 1.1.10.13 і `lz4-java` до 1.11.4. До оновлення шість образів мали по 15 знахідок рівня High.
- `dependency-check.json` – OWASP Dependency-Check 13.1.0, 239 залежностей.
- Gitleaks 8.30.1: 147 комітів, секретів не знайдено.
