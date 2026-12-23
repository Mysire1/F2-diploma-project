package chnu.edu.campaign.application;

import chnu.edu.campaign.application.port.CampaignRepository;
import chnu.edu.campaign.application.port.EventPublisher;
import chnu.edu.campaign.application.port.RemainingStore;
import chnu.edu.campaign.application.port.RemainingStore.ReserveResult;
import chnu.edu.campaign.application.port.TransactionRunner;
import chnu.edu.campaign.domain.Campaign;
import chnu.edu.campaign.domain.DomainException;
import chnu.edu.campaign.domain.Investment;
import chnu.edu.campaign.domain.InvestmentStatus;
import chnu.edu.common.id.UuidV7Generator;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Інвестування в кампанію (UC-01, кроки 3–5; алгоритм 2.6.5, кроки 1–5): ідемпотентність за
 * {@code Idempotency-Key}, атомарне резервування залишку в Redis (SRS-FUN-04), створення інвестиції й події
 * {@code InvestmentReserved} однією транзакцією Campaign DB; якщо транзакцію не зафіксовано, резерв
 * повертається в залишок (EF-01C).
 */
public final class InvestmentService {

    private final CampaignRepository repository;
    private final RemainingStore remaining;
    private final EventPublisher events;
    private final TransactionRunner transactions;
    private final UuidV7Generator ids;
    private final Clock clock;

    public InvestmentService(CampaignRepository repository, RemainingStore remaining, EventPublisher events,
                             TransactionRunner transactions, UuidV7Generator ids, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.remaining = Objects.requireNonNull(remaining, "remaining");
        this.events = Objects.requireNonNull(events, "events");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Результат: {@code created = false} — повтор запиту з тим самим ключем повертає першу інвестицію. */
    public record InvestResult(Investment investment, boolean created) {
    }

    public InvestResult invest(UUID investorId, UUID campaignId, String idempotencyKey, long amountMinor) {
        var existing = repository.findInvestmentByKey(investorId, idempotencyKey);
        if (existing.isPresent()) {
            return new InvestResult(existing.get(), false);
        }
        Campaign campaign = repository.findCampaign(campaignId).orElseThrow(() -> new DomainException(
                DomainException.Kind.NOT_FOUND, "campaign-not-found", "Campaign " + campaignId + " not found"));
        Instant now = clock.instant();
        long shares = campaign.sharesFor(amountMinor, investorId, now);

        UUID investmentId = ids.next();
        ReserveResult reserved = remaining.reserve(campaignId, investmentId, investorId, amountMinor);
        if (reserved == ReserveResult.MISSING) {
            remaining.initialize(campaignId, campaign.targetAmountMinor() - repository.heldAmount(campaignId));
            reserved = remaining.reserve(campaignId, investmentId, investorId, amountMinor);
        }
        if (reserved == ReserveResult.INSUFFICIENT) {
            throw new DomainException(DomainException.Kind.UNPROCESSABLE, "insufficient-remaining",
                    "Amount exceeds the remaining amount of the campaign");
        }
        if (reserved == ReserveResult.MISSING) {
            throw new DomainException(DomainException.Kind.NOT_FOUND, "campaign-not-found",
                    "Campaign " + campaignId + " not found");
        }

        Investment investment = new Investment(investmentId, campaignId, investorId, amountMinor, shares,
                InvestmentStatus.RESERVED, idempotencyKey, null, now, now, 0);
        try {
            transactions.inTransaction(() -> {
                repository.insertInvestment(investment);
                events.publish("Investment", investmentId, "InvestmentReserved", Map.of(
                        "investmentId", investmentId, "campaignId", campaignId, "investorId", investorId,
                        "amountMinor", amountMinor, "shares", shares));
                return null;
            });
        } catch (DuplicateInvestmentException e) {
            releaseQuietly(campaignId, investmentId, amountMinor);
            return new InvestResult(repository.findInvestmentByKey(investorId, idempotencyKey).orElseThrow(), false);
        } catch (RuntimeException e) {
            releaseQuietly(campaignId, investmentId, amountMinor);
            throw new ServiceUnavailableException("Investment was not stored", e);
        }
        return new InvestResult(investment, true);
    }

    private void releaseQuietly(UUID campaignId, UUID investmentId, long amountMinor) {
        remaining.release(campaignId, amountMinor);
        remaining.clearReservation(investmentId);
    }
}
