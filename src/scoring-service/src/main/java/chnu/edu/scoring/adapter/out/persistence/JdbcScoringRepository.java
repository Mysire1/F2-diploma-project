package chnu.edu.scoring.adapter.out.persistence;

import chnu.edu.scoring.application.port.ScoringRepository;
import chnu.edu.scoring.domain.Assessment;
import chnu.edu.scoring.domain.Rating;
import chnu.edu.scoring.domain.RegionRisk;
import chnu.edu.scoring.domain.ReturnSimulation;
import chnu.edu.scoring.domain.ScoringInput;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class JdbcScoringRepository implements ScoringRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    JdbcScoringRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public StoredProfile saveProfile(UUID campaignId, ScoringInput input, Instant now) {
        jdbc.update("""
                INSERT INTO scoring_profiles (campaign_id, founded_on, annual_revenue_minor, industry_code, region_code,
                                              target_return_bp, return_cap_bp, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (campaign_id) DO UPDATE SET
                    founded_on = EXCLUDED.founded_on, annual_revenue_minor = EXCLUDED.annual_revenue_minor,
                    industry_code = EXCLUDED.industry_code, region_code = EXCLUDED.region_code,
                    target_return_bp = EXCLUDED.target_return_bp, return_cap_bp = EXCLUDED.return_cap_bp,
                    updated_at = EXCLUDED.updated_at, version = scoring_profiles.version + 1
                """, campaignId, input.foundedOn(), input.annualRevenueMinor(), input.industryCode(),
                input.regionCode(), input.targetReturnBp(), input.returnCapBp(), Timestamp.from(now));
        return new StoredProfile(campaignId, input, now);
    }

    @Override
    public Optional<StoredProfile> findProfile(UUID campaignId) {
        return jdbc.query("SELECT * FROM scoring_profiles WHERE campaign_id = ?", (rs, row) -> new StoredProfile(
                campaignId, new ScoringInput(rs.getDate("founded_on").toLocalDate(), rs.getLong("annual_revenue_minor"),
                        rs.getString("industry_code"), rs.getString("region_code"), rs.getInt("target_return_bp"),
                        rs.getInt("return_cap_bp")), rs.getTimestamp("updated_at").toInstant()), campaignId)
                .stream().findFirst();
    }

    @Override
    public Optional<Assessment> findAssessment(UUID campaignId) {
        return jdbc.query("SELECT * FROM assessments WHERE campaign_id = ?", this::mapAssessment, campaignId)
                .stream().findFirst();
    }

    @Override
    public void saveAssessment(Assessment assessment) {
        String factors;
        try {
            factors = objectMapper.writeValueAsString(assessment.rating().factorScores());
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
        ReturnSimulation.Result simulation = assessment.simulation();
        RegionRisk risk = assessment.regionRisk();
        jdbc.update("""
                INSERT INTO assessments (campaign_id, score, rating_class, factor_scores, scenarios, expected_return_bp,
                                         loss_probability_bp, value_at_risk_95_bp, adverse_weather_probability_bp,
                                         mined_area_share_bp, distance_to_combat_zone_km, computed_at)
                VALUES (?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (campaign_id) DO UPDATE SET
                    score = EXCLUDED.score, rating_class = EXCLUDED.rating_class,
                    factor_scores = EXCLUDED.factor_scores, scenarios = EXCLUDED.scenarios,
                    expected_return_bp = EXCLUDED.expected_return_bp,
                    loss_probability_bp = EXCLUDED.loss_probability_bp,
                    value_at_risk_95_bp = EXCLUDED.value_at_risk_95_bp,
                    adverse_weather_probability_bp = EXCLUDED.adverse_weather_probability_bp,
                    mined_area_share_bp = EXCLUDED.mined_area_share_bp,
                    distance_to_combat_zone_km = EXCLUDED.distance_to_combat_zone_km,
                    computed_at = EXCLUDED.computed_at
                """, assessment.campaignId(), assessment.rating().score(), assessment.rating().grade().name(),
                factors, simulation.scenarios(), simulation.expectedReturnBp(), simulation.lossProbabilityBp(),
                simulation.valueAtRisk95Bp(), risk.adverseWeatherProbabilityBp(), risk.minedAreaShareBp(),
                risk.distanceToCombatZoneKm(), Timestamp.from(assessment.computedAt()));
    }

    @Override
    public void deleteAssessment(UUID campaignId) {
        jdbc.update("DELETE FROM assessments WHERE campaign_id = ?", campaignId);
    }

    @Override
    public boolean markProcessed(String consumerGroup, UUID messageId, Instant now) {
        return jdbc.update("INSERT INTO processed_messages (consumer_group, message_id, processed_at)"
                + " VALUES (?, ?, ?) ON CONFLICT DO NOTHING", consumerGroup, messageId, Timestamp.from(now)) == 1;
    }

    @Override
    public void saveCampaign(UUID campaignId, String status, String title, Long sharePriceMinor, Instant now) {
        jdbc.update("""
                INSERT INTO campaigns (campaign_id, status, title, share_price_minor, updated_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (campaign_id) DO UPDATE SET
                    status = EXCLUDED.status,
                    title = COALESCE(EXCLUDED.title, campaigns.title),
                    share_price_minor = COALESCE(EXCLUDED.share_price_minor, campaigns.share_price_minor),
                    updated_at = EXCLUDED.updated_at
                """, campaignId, status, title, sharePriceMinor, Timestamp.from(now));
    }

    @Override
    public List<CampaignListing> fundraisingCampaigns() {
        return jdbc.query("""
                SELECT c.campaign_id, c.title, c.share_price_minor FROM campaigns c
                JOIN scoring_profiles p ON p.campaign_id = c.campaign_id
                WHERE c.status = 'FUNDRAISING' AND c.share_price_minor IS NOT NULL
                ORDER BY c.campaign_id
                """, (rs, row) -> new CampaignListing(rs.getObject("campaign_id", UUID.class), rs.getString("title"),
                rs.getLong("share_price_minor")));
    }

    private Assessment mapAssessment(ResultSet rs, int row) throws SQLException {
        Map<String, Integer> factors;
        try {
            factors = objectMapper.readValue(rs.getString("factor_scores"), new TypeReference<>() {
            });
        } catch (JacksonException e) {
            throw new SQLException("Corrupted factor scores", e);
        }
        Rating rating = new Rating(rs.getInt("score"), Rating.Grade.valueOf(rs.getString("rating_class")), factors);
        ReturnSimulation.Result simulation = new ReturnSimulation.Result(rs.getInt("scenarios"),
                rs.getInt("expected_return_bp"), rs.getInt("loss_probability_bp"), rs.getInt("value_at_risk_95_bp"));
        Integer distance = rs.getObject("distance_to_combat_zone_km", Integer.class);
        RegionRisk risk = distance == null ? null : new RegionRisk(rs.getInt("adverse_weather_probability_bp"),
                rs.getInt("mined_area_share_bp"), distance);
        return new Assessment(rs.getObject("campaign_id", UUID.class), rating, simulation, risk,
                rs.getTimestamp("computed_at").toInstant());
    }
}
