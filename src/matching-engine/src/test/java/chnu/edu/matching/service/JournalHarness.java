package chnu.edu.matching.service;

import chnu.edu.matching.Side;
import chnu.edu.matching.command.CancelOrder;
import chnu.edu.matching.command.EngineCommand;
import chnu.edu.matching.command.PlaceOrder;
import chnu.edu.matching.service.adapter.kafka.CommandMessage;
import chnu.edu.matching.service.application.CommandProcessor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.ListOffsetsResult;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** Допоміжні операції інтеграційних тестів журналу: запуск сервісу, запис команд, очікування обробки. */
final class JournalHarness implements AutoCloseable {

    static final ObjectMapper JSON = JsonMapper.builder().findAndAddModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();

    private final String commandsTopic;
    private final String groupId;
    private final String[] extraProperties;
    private final KafkaProducer<String, String> producer;
    private final AdminClient admin;

    JournalHarness(String suffix, String... extraProperties) {
        this.commandsTopic = "orders.commands." + suffix;
        this.groupId = "matching-engine-" + suffix;
        String[] own = {
            "matching.topics.commands=" + commandsTopic,
            "matching.topics.commands-dlq=orders.commands.dlq." + suffix,
            "matching.topics.events=matching.events." + suffix,
            "spring.kafka.consumer.group-id=" + groupId,
            "spring.kafka.producer.transaction-id-prefix=matching-" + suffix + "-",
            "server.port=0",
            "logging.level.root=WARN",
            "matching.release.enabled=false",
        };
        this.extraProperties = Stream.of(Infrastructure.springProperties(), own, extraProperties)
                .flatMap(Stream::of).toArray(String[]::new);
        Properties producerProps = new Properties();
        producerProps.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, Infrastructure.KAFKA.getBootstrapServers());
        producerProps.put(ProducerConfig.ACKS_CONFIG, "all");
        producerProps.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        this.producer = new KafkaProducer<>(producerProps, new StringSerializer(), new StringSerializer());
        this.admin = AdminClient.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG,
                Infrastructure.KAFKA.getBootstrapServers()));
    }

    String eventsTopic() {
        return commandsTopic.replace("orders.commands.", "matching.events.");
    }

    String dlqTopic() {
        return commandsTopic.replace("orders.commands.", "orders.commands.dlq.");
    }

    ConfigurableApplicationContext start() {
        ConfigurableApplicationContext context = new SpringApplicationBuilder(MatchingEngineApplication.class)
                .run(Stream.of(extraProperties).map(p -> "--" + p).toArray(String[]::new));
        awaitLeaders(commandsTopic, Duration.ofSeconds(60));
        return context;
    }

    /**
     * Чекає, доки всі розділи щойно створеного топіка отримають лідера. Без цього ідемпотентний продюсер
     * може отримати NOT_LEADER_OR_FOLLOWER і зависнути до delivery.timeout (спостерігалося на CI).
     */
    private void awaitLeaders(String topic, Duration timeout) {
        await(timeout, () -> {
            try {
                return admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions().stream()
                        .allMatch(partition -> partition.leader() != null && !partition.leader().isEmpty()
                                && !partition.isr().isEmpty());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (ExecutionException e) {
                return false;
            }
        });
    }

    static CommandProcessor processor(ConfigurableApplicationContext context) {
        return context.getBean(CommandProcessor.class);
    }

    void send(UUID instrumentId, EngineCommand command) {
        sendRaw(instrumentId.toString(), json(CommandMessage.of(command)));
    }

    /** Асинхронний запис пакета команд з очікуванням підтвердження всіх записів. */
    void sendAll(List<Map.Entry<UUID, EngineCommand>> commands) {
        List<Future<?>> sent = new ArrayList<>(commands.size());
        commands.forEach(c -> sent.add(producer.send(new ProducerRecord<>(commandsTopic, c.getKey().toString(),
                json(CommandMessage.of(c.getValue()))))));
        producer.flush();
        try {
            for (Future<?> future : sent) {
                future.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Command was not written to the journal", e);
        }
    }

    long journalRecords() {
        return endOffsets(commandsTopic).values().stream().mapToLong(Long::longValue).sum();
    }

    void sendRaw(String key, String value) {
        try {
            producer.send(new ProducerRecord<>(commandsTopic, key, value)).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Чекає, доки сервіс зафіксує offset усіх записаних команд. */
    void awaitCommitted(Duration timeout) {
        await(timeout, () -> {
            Map<TopicPartition, Long> end = endOffsets(commandsTopic);
            Map<TopicPartition, OffsetAndMetadata> committed = committedOffsets();
            return end.entrySet().stream().allMatch(e -> e.getValue() == 0
                    || (committed.get(e.getKey()) != null && committed.get(e.getKey()).offset() >= e.getValue()));
        });
    }

    /** Читає всі зафіксовані повідомлення топіка (isolation.level = read_committed). */
    List<String> readCommitted(String topic) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, Infrastructure.KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed");
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        List<String> values = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer =
                     new KafkaConsumer<>(props, new StringDeserializer(), new StringDeserializer())) {
            List<TopicPartition> partitions = consumer.partitionsFor(topic).stream()
                    .map(info -> new TopicPartition(topic, info.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> end = consumer.endOffsets(partitions);
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (partitions.stream().anyMatch(p -> consumer.position(p) < end.get(p))) {
                consumer.poll(Duration.ofMillis(200)).forEach(r -> values.add(r.value()));
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("Timed out reading " + topic);
                }
            }
        }
        return values;
    }

    static void await(Duration timeout, BooleanSupplier condition) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("Condition not met within " + timeout);
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    /** Детермінований потік команд: лімітні й ринкові заявки трьох власників і скасування. */
    static List<Map.Entry<UUID, EngineCommand>> commands(long seed, int count, List<UUID> instruments,
                                                         Instant submittedAt, long idOffset) {
        Random random = new Random(seed);
        List<UUID> owners = List.of(new UUID(7, 1), new UUID(7, 2), new UUID(7, 3));
        List<Map.Entry<UUID, PlaceOrder>> placed = new ArrayList<>();
        List<Map.Entry<UUID, EngineCommand>> result = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            UUID instrument = instruments.get(random.nextInt(instruments.size()));
            if (random.nextInt(10) == 0 && !placed.isEmpty()) {
                Map.Entry<UUID, PlaceOrder> target = placed.get(random.nextInt(placed.size()));
                result.add(Map.entry(target.getKey(), new CancelOrder(target.getValue().orderId(),
                        target.getValue().ownerId())));
                continue;
            }
            UUID owner = owners.get(random.nextInt(owners.size()));
            Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
            UUID orderId = new UUID(idOffset, i + 1L);
            PlaceOrder order = random.nextInt(5) == 0
                    ? PlaceOrder.market(orderId, owner, side, 1 + random.nextInt(10), submittedAt)
                    : PlaceOrder.limit(orderId, owner, side, (97 + random.nextInt(7)) * 100L, 1 + random.nextInt(20),
                    submittedAt);
            placed.add(Map.entry(instrument, order));
            result.add(Map.entry(instrument, order));
        }
        return result;
    }

    private Map<TopicPartition, Long> endOffsets(String topic) {
        try {
            List<TopicPartition> partitions = admin.describeTopics(List.of(topic)).allTopicNames().get()
                    .get(topic).partitions().stream()
                    .map(info -> new TopicPartition(topic, info.partition())).toList();
            ListOffsetsResult offsets = admin.listOffsets(partitions.stream()
                    .collect(Collectors.toMap(p -> p, p -> OffsetSpec.latest())));
            return offsets.all().get().entrySet().stream()
                    .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().offset()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            return Map.of(new TopicPartition(topic, 0), 1L);
        }
    }

    private Map<TopicPartition, OffsetAndMetadata> committedOffsets() {
        try {
            return admin.listConsumerGroupOffsets(groupId).partitionsToOffsetAndMetadata().get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            return Map.of();
        }
    }

    private static String json(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        producer.close();
        admin.close();
    }
}
