# Середовище експерименту matching-recovery

| Параметр | Значення |
| --- | --- |
| CPU | Apple M4 |
| Логічних процесорів (JVM) | 10 |
| RAM | 16 ГіБ |
| ОС | Mac OS X 27.2 (aarch64) |
| JDK | OpenJDK 64-Bit Server VM 21.0.9 |
| Прапорці JVM | `-Dexperiments.dir=/Users/kostiantynsmozhevskykh/IdeaProjects/F2-diploma-project/experiments -Dopenapi.spec=/Users/kostiantynsmozhevskykh/IdeaProjects/F2-diploma-project/docs/api/openapi.yaml -Dorg.gradle.internal.worker.tmpdir=/Users/kostiantynsmozhevskykh/IdeaProjects/F2-diploma-project/src/matching-engine/build/tmp/recoveryExperiment/work -javaagent:/Users/kostiantynsmozhevskykh/IdeaProjects/F2-diploma-project/src/matching-engine/build/tmp/.cache/expanded/zip_de5b814f47a500b3abc8f352da122838/jacocoagent.jar=destfile=build/jacoco/recoveryExperiment.exec,append=true,inclnolocationclasses=false,dumponexit=true,output=file,jmx=false -Xmx512m -Dfile.encoding=UTF-8 -Duser.country=UA -Duser.language=en -Duser.variant -ea` |
| Max heap | 512 МіБ |
| Kafka | apache/kafka:4.4.0 (Testcontainers, Docker Desktop) |
| PostgreSQL | postgres:16.16-alpine (Testcontainers, Docker Desktop) |
| Docker | 29.1.3 |

Сервіс і брокер працюють на одному вузлі; ліміти контейнерів (PERF-06) не застосовувались.

## Примітка

Це повтор вимірювання на фінальній версії коду. Перша спроба того самого дня завершилася помилкою: у другому сценарії продюсер Kafka 120 с не отримував відповіді брокера (`TimeoutException`), тому результати не записано. Друга спроба пройшла повністю. Причина – у тестовому продюсері: на щойно створеному топіку перший пакет ідемпотентного продюсера отримував тимчасову помилку, брокер приймав наступний, а повтор першого відхиляв як `OutOfOrderSequence`. У перевірці на 60 нових топіках із 5 одночасними запитами зависло 20 відправлень із 30, з одним – 0 із 30; стенд переведено на один запит.
