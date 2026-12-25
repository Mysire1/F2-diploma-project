package chnu.edu.portfolio.adapter.out.persistence;

import chnu.edu.portfolio.application.port.RiskProfileRepository;
import chnu.edu.portfolio.domain.RiskProfileType;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class JdbcRiskProfileRepository implements RiskProfileRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    JdbcRiskProfileRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public void save(StoredRiskProfile profile) {
        String answers;
        try {
            answers = objectMapper.writeValueAsString(profile.answers());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        jdbc.update("""
                INSERT INTO risk_profiles (investor_id, profile, score, answers, questionnaire_version, answered_at)
                VALUES (?, CAST(? AS risk_profile), ?, CAST(? AS jsonb), ?, ?)
                ON CONFLICT (investor_id) DO UPDATE SET
                    profile = EXCLUDED.profile, score = EXCLUDED.score, answers = EXCLUDED.answers,
                    questionnaire_version = EXCLUDED.questionnaire_version, answered_at = EXCLUDED.answered_at,
                    version = risk_profiles.version + 1
                """, profile.investorId(), profile.profile().name(), profile.score(), answers,
                profile.questionnaireVersion(), Timestamp.from(profile.answeredAt()));
    }

    @Override
    public Optional<StoredRiskProfile> find(UUID investorId) {
        return jdbc.query("SELECT * FROM risk_profiles WHERE investor_id = ?", this::map, investorId)
                .stream().findFirst();
    }

    private StoredRiskProfile map(ResultSet rs, int row) throws SQLException {
        List<Integer> answers;
        try {
            answers = objectMapper.readValue(rs.getString("answers"), new TypeReference<>() {
            });
        } catch (JsonProcessingException e) {
            throw new SQLException("Corrupted answers", e);
        }
        return new StoredRiskProfile(rs.getObject("investor_id", UUID.class),
                RiskProfileType.valueOf(rs.getString("profile")), rs.getInt("score"), answers,
                rs.getInt("questionnaire_version"), rs.getTimestamp("answered_at").toInstant());
    }
}
