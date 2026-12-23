package chnu.edu.ledger.adapter.out.persistence;

import chnu.edu.ledger.application.SagaRecord;
import chnu.edu.ledger.application.port.SagaRepository;
import chnu.edu.ledger.domain.saga.InvestmentSaga;
import chnu.edu.ledger.domain.saga.SagaStatus;
import chnu.edu.ledger.domain.saga.SagaStep;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class JdbcSagaRepository implements SagaRepository {

    static final String SAGA_TYPE = "InvestmentSaga";
    private static final String COLUMNS = "id, business_key, current_step, status, attempts, deadline_at, payload";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    JdbcSagaRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean markProcessed(String consumerGroup, UUID messageId, Instant now) {
        return jdbc.update("INSERT INTO processed_messages (consumer_group, message_id, processed_at)"
                + " VALUES (?, ?, ?) ON CONFLICT DO NOTHING", consumerGroup, messageId, Timestamp.from(now)) == 1;
    }

    @Override
    public boolean insert(SagaRecord record, Instant now) {
        InvestmentSaga saga = record.saga();
        return jdbc.update("""
                INSERT INTO saga_instances (id, saga_type, business_key, current_step, status, attempts, deadline_at,
                                            payload, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, CAST(? AS saga_status), ?, ?, CAST(? AS jsonb), ?, ?, 0)
                ON CONFLICT ON CONSTRAINT saga_instances_business_key_uk DO NOTHING
                """, saga.sagaId(), SAGA_TYPE, saga.investmentId(), saga.step().name(), saga.status().name(),
                saga.attempts(), Timestamp.from(saga.deadlineAt()), payload(record), Timestamp.from(now),
                Timestamp.from(now)) == 1;
    }

    @Override
    public Optional<SagaRecord> lockByInvestment(UUID investmentId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM saga_instances WHERE saga_type = ? AND business_key = ?"
                + " FOR UPDATE", this::map, SAGA_TYPE, investmentId).stream().findFirst();
    }

    @Override
    public List<SagaRecord> lockDuePaymentRequests(Instant now, int limit) {
        return jdbc.query("""
                SELECT %s FROM saga_instances
                WHERE saga_type = ? AND status = 'STARTED'
                  AND (payload ->> 'nextAttemptAt')::timestamptz <= ?
                ORDER BY created_at
                LIMIT ?
                FOR UPDATE SKIP LOCKED
                """.formatted(COLUMNS), this::map, SAGA_TYPE, Timestamp.from(now), limit);
    }

    @Override
    public List<SagaRecord> lockExpired(Instant now, int limit) {
        return jdbc.query("""
                SELECT %s FROM saga_instances
                WHERE status IN ('STARTED', 'AWAITING_PAYMENT') AND deadline_at <= ?
                  AND saga_type = ? AND current_step <> 'MANUAL_REVIEW'
                ORDER BY deadline_at
                LIMIT ?
                FOR UPDATE SKIP LOCKED
                """.formatted(COLUMNS), this::map, Timestamp.from(now), SAGA_TYPE, limit);
    }

    @Override
    public void update(SagaRecord record, Instant now) {
        InvestmentSaga saga = record.saga();
        jdbc.update("""
                UPDATE saga_instances
                SET current_step = ?, status = CAST(? AS saga_status), attempts = ?, payload = CAST(? AS jsonb),
                    updated_at = ?, version = version + 1
                WHERE id = ?
                """, saga.step().name(), saga.status().name(), saga.attempts(), payload(record), Timestamp.from(now),
                saga.sagaId());
    }

    private String payload(SagaRecord record) {
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("campaignId", record.saga().campaignId().toString());
        payload.put("investorId", record.investorId().toString());
        payload.put("amountMinor", record.saga().amountMinor());
        payload.put("shares", record.shares());
        if (record.paymentId() != null) {
            payload.put("paymentId", record.paymentId());
        }
        if (record.paymentUrl() != null) {
            payload.put("paymentUrl", record.paymentUrl());
        }
        if (record.nextAttemptAt() != null) {
            payload.put("nextAttemptAt", record.nextAttemptAt().toString());
        }
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private SagaRecord map(ResultSet rs, int row) throws SQLException {
        JsonNode payload;
        try {
            payload = objectMapper.readTree(rs.getString("payload"));
        } catch (JsonProcessingException e) {
            throw new SQLException("Corrupted saga payload", e);
        }
        InvestmentSaga saga = InvestmentSaga.restore(rs.getObject("id", UUID.class),
                rs.getObject("business_key", UUID.class), UUID.fromString(payload.path("campaignId").asText()),
                payload.path("amountMinor").asLong(), rs.getTimestamp("deadline_at").toInstant(),
                SagaStatus.valueOf(rs.getString("status")), SagaStep.valueOf(rs.getString("current_step")),
                rs.getInt("attempts"));
        return new SagaRecord(saga, UUID.fromString(payload.path("investorId").asText()),
                payload.path("shares").asLong(), text(payload, "paymentId"), text(payload, "paymentUrl"),
                payload.hasNonNull("nextAttemptAt") ? Instant.parse(payload.path("nextAttemptAt").asText()) : null);
    }

    private static String text(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.path(field).asText() : null;
    }
}
