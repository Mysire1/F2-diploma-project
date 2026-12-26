package chnu.edu.scoring.application;

import chnu.edu.scoring.application.port.HazardRiskSource;
import chnu.edu.scoring.application.port.ScoringRepository;
import chnu.edu.scoring.application.port.TransactionRunner;
import chnu.edu.scoring.application.port.WeatherRiskSource;
import chnu.edu.scoring.domain.Assessment;
import chnu.edu.scoring.domain.RegionRisk;
import chnu.edu.scoring.domain.ScoringInput;
import chnu.edu.scoring.domain.ScoringModel;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ScoringService {

    public static final String CONSUMER_GROUP = "scoring-service-campaigns";

    private static final Logger log = LoggerFactory.getLogger(ScoringService.class);

    private final ScoringRepository repository;
    private final WeatherRiskSource weather;
    private final HazardRiskSource hazards;
    private final TransactionRunner transactions;
    private final ScoringModel model;
    private final Assessment.SimulationSettings settings;
    private final Clock clock;
    private final Duration cacheTtl;

    public ScoringService(ScoringRepository repository, WeatherRiskSource weather, HazardRiskSource hazards,
                          TransactionRunner transactions, ScoringModel model, Assessment.SimulationSettings settings,
                          Clock clock, Duration cacheTtl) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.weather = Objects.requireNonNull(weather, "weather");
        this.hazards = Objects.requireNonNull(hazards, "hazards");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.model = Objects.requireNonNull(model, "model");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.cacheTtl = Objects.requireNonNull(cacheTtl, "cacheTtl");
    }

    public record Evaluation(Assessment assessment, String regionCode, boolean stale) {
    }

    public record Offer(UUID campaignId, String title, long sharePriceMinor, Assessment assessment) {
    }

    public ScoringModel model() {
        return model;
    }

    public ScoringRepository.StoredProfile saveProfile(UUID campaignId, ScoringInput input) {
        return transactions.inTransaction(() -> {
            ScoringRepository.StoredProfile stored = repository.saveProfile(campaignId, input,
                    clock.instant().truncatedTo(ChronoUnit.MICROS));
            repository.deleteAssessment(campaignId);
            return stored;
        });
    }

    public Evaluation assess(UUID campaignId) {
        ScoringInput input = repository.findProfile(campaignId)
                .orElseThrow(() -> new ProfileNotFoundException("No scoring profile for campaign " + campaignId))
                .input();
        Optional<Assessment> cached = repository.findAssessment(campaignId);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (cached.isPresent() && cached.get().computedAt().plus(cacheTtl).isAfter(now)) {
            return new Evaluation(cached.get(), input.regionCode(), false);
        }
        RegionRisk risk;
        try {
            HazardRiskSource.Hazard hazard = hazards.hazard(input.regionCode());
            risk = new RegionRisk(weather.adverseWeatherProbabilityBp(input.regionCode()), hazard.minedAreaShareBp(),
                    hazard.distanceToCombatZoneKm());
        } catch (RiskDataUnavailableException e) {
            if (cached.isPresent()) {
                log.warn("Risk data unavailable for campaign {}, returning the stored assessment", campaignId);
                return new Evaluation(cached.get(), input.regionCode(), true);
            }
            throw e;
        }
        Assessment assessment = Assessment.compute(campaignId, input, risk, model, settings, now,
                LocalDate.ofInstant(now, ZoneOffset.UTC));
        transactions.inTransaction(() -> {
            repository.saveAssessment(assessment);
            return null;
        });
        return new Evaluation(assessment, input.regionCode(), false);
    }

    public List<Offer> fundraisingOffers() {
        List<Offer> offers = new ArrayList<>();
        for (ScoringRepository.CampaignListing campaign : repository.fundraisingCampaigns()) {
            try {
                offers.add(new Offer(campaign.campaignId(), campaign.title(), campaign.sharePriceMinor(),
                        assess(campaign.campaignId()).assessment()));
            } catch (ProfileNotFoundException | RiskDataUnavailableException e) {
                log.debug("Campaign {} skipped: {}", campaign.campaignId(), e.getMessage());
            }
        }
        return offers;
    }

    public boolean onCampaignStatusChanged(UUID messageId, UUID campaignId, String status, String title,
                                           Long sharePriceMinor) {
        return transactions.inTransaction(() -> {
            Instant now = clock.instant();
            if (!repository.markProcessed(CONSUMER_GROUP, messageId, now)) {
                return false;
            }
            repository.saveCampaign(campaignId, status, title, sharePriceMinor, now);
            return true;
        });
    }
}
