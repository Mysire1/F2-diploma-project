package chnu.edu.campaign.application;

import chnu.edu.campaign.application.port.CampaignRepository;
import chnu.edu.campaign.application.port.EventPublisher;
import chnu.edu.campaign.application.port.RemainingStore;
import chnu.edu.campaign.application.port.TransactionRunner;
import chnu.edu.campaign.domain.Campaign;
import chnu.edu.campaign.domain.CampaignStatus;
import chnu.edu.campaign.domain.Investment;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Обробка подій Saga інвестування (алгоритм 2.6.5, присвоєння {@code inv.status}, {@code inv.paymentUrl} і
 * {@code RELEASE}, які виконує Campaign Service). Повторна доставка повідомлення відкидається за
 * {@code processed_messages} у тій самій транзакції (Idempotent Consumer, SRS-NFR-REL-02); залишок у Redis
 * змінюється лише після фіксації транзакції.
 */
public final class SagaEventHandler {

    public static final String CONSUMER_GROUP = "campaign-service-saga";
    public static final UUID SYSTEM_ACTOR = new UUID(0, 0);

    private final CampaignRepository repository;
    private final RemainingStore remaining;
    private final EventPublisher events;
    private final TransactionRunner transactions;
    private final Clock clock;

    public SagaEventHandler(CampaignRepository repository, RemainingStore remaining, EventPublisher events,
                            TransactionRunner transactions, Clock clock) {
        this.repository = repository;
        this.remaining = remaining;
        this.events = events;
        this.transactions = transactions;
        this.clock = clock;
    }

    private record Effect(Investment investment, boolean releaseRemaining, boolean clearReservation) {
        static final Effect NONE = new Effect(null, false, false);
    }

    /** @return {@code false}, якщо повідомлення вже оброблено раніше */
    public boolean handle(UUID messageId, String eventType, UUID investmentId, String paymentUrl) {
        Effect effect = transactions.inTransaction(() -> {
            Instant now = clock.instant();
            if (!repository.markProcessed(CONSUMER_GROUP, messageId, now)) {
                return null;
            }
            Investment current = repository.lockInvestment(investmentId).orElse(null);
            if (current == null) {
                return Effect.NONE;
            }
            return switch (eventType) {
                case "InvestmentPaymentPending" -> save(current, current.paymentPending(paymentUrl, now), false, false);
                case "InvestmentConfirmed" -> confirm(current, now);
                case "InvestmentFailed" -> save(current, current.failed(now), true, true);
                default -> Effect.NONE;
            };
        });
        if (effect == null) {
            return false;
        }
        if (effect.releaseRemaining()) {
            remaining.release(effect.investment().campaignId(), effect.investment().amountMinor());
        }
        if (effect.clearReservation()) {
            remaining.clearReservation(effect.investment().id());
        }
        return true;
    }

    private Effect save(Investment before, Investment after, boolean release, boolean clear) {
        if (after == before) {
            return Effect.NONE;
        }
        repository.updateInvestment(after);
        return new Effect(after, release, clear);
    }

    /** UC-01, крок 11: підтвердження; якщо кампанію повністю профінансовано — перехід у ESCROW. */
    private Effect confirm(Investment before, Instant now) {
        Investment after = before.confirmed(now);
        if (after == before) {
            return Effect.NONE;
        }
        repository.updateInvestment(after);
        Campaign campaign = repository.lockCampaign(after.campaignId()).orElseThrow();
        if (campaign.status() == CampaignStatus.FUNDRAISING
                && repository.confirmedAmount(campaign.id()) == campaign.targetAmountMinor()) {
            Campaign.Transition transition = campaign.transitionTo(CampaignStatus.ESCROW, SYSTEM_ACTOR,
                    "fully funded", now);
            repository.updateCampaignStatus(transition);
            events.publish("Campaign", campaign.id(), "CampaignStatusChanged", Map.of("campaignId", campaign.id(),
                    "from", transition.from().name(), "to", transition.to().name(), "actorId", SYSTEM_ACTOR));
        }
        return new Effect(after, false, true);
    }
}
