package chnu.edu.matching.service;

import static org.assertj.core.api.Assertions.assertThat;

import chnu.edu.matching.MatchingEngine;
import chnu.edu.matching.command.EngineCommand;
import chnu.edu.matching.service.application.CommandProcessor;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

@Tag("experiment")
class RecoveryExperiment {

    private static final int COMMANDS = 20_000;
    private static final int INSTRUMENTS = 10;
    private static final int RESTARTS = 5;
    private static final Instant SUBMITTED_AT = Instant.parse("2027-01-10T10:00:00Z");

    @Test
    void measureRecoveryTime() throws IOException {
        List<UUID> instruments = IntStream.range(0, INSTRUMENTS).mapToObj(i -> new UUID(2, i)).toList();
        List<Map<String, Object>> scenarios = new ArrayList<>();
        for (int snapshotEvery : new int[] {1_000, 10_000_000}) {
            scenarios.add(scenario(snapshotEvery, instruments));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("requirement", "SRS-NFR-REL-04 (RTO <= 60 s)");
        result.put("commands", COMMANDS);
        result.put("instruments", INSTRUMENTS);
        result.put("partitions", 3);
        result.put("restartsPerScenario", RESTARTS);
        result.put("measuredAt", Instant.now().toString());
        result.put("scenarios", scenarios);

        Path dir = Path.of(System.getProperty("experiments.dir", "experiments"))
                .resolve(LocalDate.now(ZoneOffset.UTC) + "-matching-recovery");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("results.json"),
                JournalHarness.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(result));
        Files.writeString(dir.resolve("environment.md"), environment());

        assertThat(scenarios)
                .flatExtracting(scenario -> (List<?>) scenario.get("runs"))
                .hasSize(scenarios.size() * RESTARTS)
                .allSatisfy(run -> assertThat(((Map<?, ?>) run).get("stateMatchesReference")).isEqualTo(true));
    }

    private Map<String, Object> scenario(int snapshotEvery, List<UUID> instruments) {
        String suffix = "exp" + snapshotEvery + "-" + System.nanoTime();
        List<Map<String, Object>> runs = new ArrayList<>();
        long ingestMs;
        long journalRecords;
        List<Map.Entry<UUID, EngineCommand>> commands =
                JournalHarness.commands(2027, COMMANDS, instruments, SUBMITTED_AT, 500);
        MatchingEngine reference = new MatchingEngine();
        commands.forEach(c -> reference.handle(c.getKey(), c.getValue()));
        try (JournalHarness journal = new JournalHarness(suffix, "matching.snapshot.every-commands=" + snapshotEvery,
                "matching.snapshot.interval=1h")) {
            ConfigurableApplicationContext initial = journal.start();
            try {
                long started = System.nanoTime();
                journal.sendAll(commands);
                journal.awaitCommitted(Duration.ofMinutes(10));
                ingestMs = (System.nanoTime() - started) / 1_000_000;
                journalRecords = journal.journalRecords();
            } finally {
                initial.close();
            }
            for (int restart = 1; restart <= RESTARTS; restart++) {
                long started = System.nanoTime();
                try (ConfigurableApplicationContext context = journal.start()) {
                    long contextMs = (System.nanoTime() - started) / 1_000_000;
                    CommandProcessor processor = JournalHarness.processor(context);
                    JournalHarness.await(Duration.ofMinutes(5), processor::isReady);
                    long readyMs = (System.nanoTime() - started) / 1_000_000;
                    int resting = instruments.stream()
                            .mapToInt(i -> processor.snapshot(i).map(s -> s.orders().size()).orElse(0)).sum();
                    Map<String, Object> run = new LinkedHashMap<>();
                    run.put("restart", restart);
                    run.put("contextStartMs", contextMs);
                    run.put("recoveryMs", readyMs);
                    run.put("restingOrdersAfterRecovery", resting);
                    run.put("stateMatchesReference", instruments.stream()
                            .allMatch(i -> processor.snapshot(i).equals(reference.snapshot(i))));
                    runs.add(run);
                }
            }
        }
        Map<String, Object> scenario = new LinkedHashMap<>();
        scenario.put("snapshotEveryCommands", snapshotEvery);
        scenario.put("description", snapshotEvery >= COMMANDS
                ? "no snapshot taken: full journal replay"
                : "snapshot every " + snapshotEvery + " commands per partition");
        scenario.put("journalRecords", journalRecords);
        scenario.put("initialIngestAndProcessMs", ingestMs);
        scenario.put("runs", runs);
        return scenario;
    }

    private static String environment() {
        Runtime runtime = Runtime.getRuntime();
        return String.join("\n",
                "# Середовище експерименту matching-recovery",
                "",
                "| Параметр | Значення |",
                "| --- | --- |",
                "| CPU | " + command("sysctl", "-n", "machdep.cpu.brand_string") + " |",
                "| Логічних процесорів (JVM) | " + runtime.availableProcessors() + " |",
                "| RAM | " + bytesToGib(command("sysctl", "-n", "hw.memsize")) + " |",
                "| ОС | " + System.getProperty("os.name") + " " + System.getProperty("os.version") + " ("
                        + System.getProperty("os.arch") + ") |",
                "| JDK | " + System.getProperty("java.vm.name") + " " + System.getProperty("java.version") + " |",
                "| Прапорці JVM | `" + String.join(" ", ManagementFactory.getRuntimeMXBean().getInputArguments())
                        .replace("|", "/") + "` |",
                "| Max heap | " + runtime.maxMemory() / (1024 * 1024) + " МіБ |",
                "| Kafka | apache/kafka:4.4.0 (Testcontainers, Docker Desktop) |",
                "| PostgreSQL | postgres:16.16-alpine (Testcontainers, Docker Desktop) |",
                "| Docker | " + command("docker", "version", "--format", "{{.Server.Version}}") + " |",
                "",
                "Сервіс і брокер працюють на одному вузлі; ліміти контейнерів (PERF-06) не застосовувались.",
                "");
    }

    private static String bytesToGib(String bytes) {
        try {
            return Long.parseLong(bytes.trim()) / (1024L * 1024 * 1024) + " ГіБ";
        } catch (NumberFormatException e) {
            return bytes;
        }
    }

    private static String command(String... args) {
        try {
            Process process = new ProcessBuilder(args).redirectErrorStream(true).start();
            try (InputStream in = process.getInputStream()) {
                String out = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
                process.waitFor();
                return out.isEmpty() ? "n/a" : out;
            }
        } catch (IOException e) {
            return "n/a";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "n/a";
        }
    }
}
