package chnu.edu.matching.service;

import static org.assertj.core.api.Assertions.assertThat;

import chnu.edu.matching.MatchResult;
import chnu.edu.matching.MatchingEngine;
import chnu.edu.matching.command.EngineCommand;
import chnu.edu.matching.event.TradeExecuted;
import chnu.edu.matching.service.application.CommandProcessor;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

/** Інтеграційний тест журналу команд, знімків і відновлення на реальних Kafka та PostgreSQL. */
class JournalRecoveryIT {

    private static final List<UUID> INSTRUMENTS = List.of(new UUID(1, 1), new UUID(1, 2), new UUID(1, 3));
    private static final Instant T0 = Instant.parse("2027-01-10T10:00:00Z");
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    @Test
    @DisplayName("SRS-NFR-REL-04, SRS-NFR-SCAL-02: restarted engine restores identical books and events are not duplicated")
    void restartRestoresBooksWithoutDuplicateEvents() {
        MatchingEngine reference = new MatchingEngine();
        long expectedTrades = 0;

        try (JournalHarness journal = new JournalHarness("recovery", "matching.snapshot.every-commands=40")) {
            try (ConfigurableApplicationContext first = journal.start()) {
                for (Map.Entry<UUID, EngineCommand> c : JournalHarness.commands(42, 300, INSTRUMENTS, T0, 100)) {
                    journal.send(c.getKey(), c.getValue());
                    expectedTrades += trades(reference.handle(c.getKey(), c.getValue()));
                }
                journal.awaitCommitted(TIMEOUT);
                assertSameBooks(JournalHarness.processor(first), reference);
            }

            try (ConfigurableApplicationContext second = journal.start()) {
                CommandProcessor processor = JournalHarness.processor(second);
                JournalHarness.await(TIMEOUT, processor::isReady);
                assertSameBooks(processor, reference);

                for (Map.Entry<UUID, EngineCommand> c : JournalHarness.commands(43, 100, INSTRUMENTS, T0, 200)) {
                    journal.send(c.getKey(), c.getValue());
                    expectedTrades += trades(reference.handle(c.getKey(), c.getValue()));
                }
                journal.awaitCommitted(TIMEOUT);
                assertSameBooks(processor, reference);
            }

            long publishedTrades = journal.readCommitted(journal.eventsTopic()).stream()
                    .filter(json -> json.contains("\"eventType\":\"TradeExecuted\""))
                    .count();
            assertThat(expectedTrades).isPositive();
            assertThat(publishedTrades).isEqualTo(expectedTrades);
        }
    }

    @Test
    @DisplayName("SRS-NFR-REL-04: without any snapshot the engine replays the whole journal to the same books")
    void fullReplayWithoutSnapshots() {
        MatchingEngine reference = new MatchingEngine();
        try (JournalHarness journal = new JournalHarness("replay", "matching.snapshot.every-commands=1000000",
                "matching.snapshot.interval=1h")) {
            try (ConfigurableApplicationContext first = journal.start()) {
                List<Map.Entry<UUID, EngineCommand>> commands = JournalHarness.commands(44, 400, INSTRUMENTS, T0, 400);
                commands.forEach(c -> reference.handle(c.getKey(), c.getValue()));
                journal.sendAll(commands);
                journal.awaitCommitted(TIMEOUT);
                assertSameBooks(JournalHarness.processor(first), reference);
            }
            try (ConfigurableApplicationContext second = journal.start()) {
                CommandProcessor processor = JournalHarness.processor(second);
                JournalHarness.await(TIMEOUT, processor::isReady);
                assertSameBooks(processor, reference);
            }
        }
    }

    @Test
    @DisplayName("Command with an unknown schema is moved to the DLQ and processing continues")
    void malformedCommandGoesToDlq() {
        try (JournalHarness journal = new JournalHarness("dlq");
             ConfigurableApplicationContext context = journal.start()) {
            journal.sendRaw(INSTRUMENTS.getFirst().toString(), "{\"schemaVersion\":99}");
            journal.sendRaw("not-a-uuid", "{}");
            List.of(JournalHarness.commands(7, 5, INSTRUMENTS, T0, 300).toArray(Map.Entry[]::new))
                    .forEach(c -> journal.send((UUID) c.getKey(), (EngineCommand) c.getValue()));
            journal.awaitCommitted(TIMEOUT);

            assertThat(journal.readCommitted(journal.dlqTopic())).hasSize(2);
            assertThat(JournalHarness.processor(context).isReady()).isTrue();
        }
    }

    private static long trades(MatchResult result) {
        return result.events().stream().filter(TradeExecuted.class::isInstance).count();
    }

    private static void assertSameBooks(CommandProcessor processor, MatchingEngine reference) {
        for (UUID instrument : INSTRUMENTS) {
            assertThat(processor.snapshot(instrument)).as("book %s", instrument)
                    .isEqualTo(reference.snapshot(instrument));
        }
    }
}
