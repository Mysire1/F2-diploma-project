package chnu.edu.distribution.application;

import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.distribution.application.port.DistributionRepository;
import chnu.edu.distribution.application.port.EventPublisher;
import chnu.edu.distribution.application.port.HolderRegister;
import chnu.edu.distribution.application.port.PayoutGateway;
import chnu.edu.distribution.application.port.TransactionRunner;
import chnu.edu.distribution.domain.Distribution;
import chnu.edu.distribution.domain.DistributionStatus;
import chnu.edu.distribution.domain.Holder;
import chnu.edu.distribution.domain.LargestRemainderDistribution;
import chnu.edu.distribution.domain.Payout;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class DistributionService {

    public static final String CONSUMER_GROUP = "distribution-service-campaigns";
    public static final String DISTRIBUTION_STATUS = "DISTRIBUTION";

    private static final Logger log = LoggerFactory.getLogger(DistributionService.class);
    private static final int BATCH = 50;

    private final DistributionRepository repository;
    private final HolderRegister register;
    private final PayoutGateway payouts;
    private final EventPublisher events;
    private final TransactionRunner transactions;
    private final UuidV7Generator ids;
    private final Clock clock;

    public DistributionService(DistributionRepository repository, HolderRegister register, PayoutGateway payouts,
                               EventPublisher events, TransactionRunner transactions, UuidV7Generator ids,
                               Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.register = Objects.requireNonNull(register, "register");
        this.payouts = Objects.requireNonNull(payouts, "payouts");
        this.events = Objects.requireNonNull(events, "events");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public record Request(UUID campaignId, long amountMinor, LocalDate recordDate, String idempotencyKey) {
    }

    public record Created(Distribution distribution, boolean fresh) {
    }

    public Created create(UUID actorId, boolean admin, Request request) {
        return transactions.inTransaction(() -> {
            DistributionRepository.CampaignInfo campaign = repository.campaign(request.campaignId())
                    .filter(c -> admin || c.issuerUserId().equals(actorId))
                    .orElseThrow(() -> new DistributionNotFoundException("Campaign " + request.campaignId()));
            var existing = repository.findByKey(request.campaignId(), request.idempotencyKey());
            if (existing.isPresent()) {
                return new Created(existing.get(), false);
            }
            if (!DISTRIBUTION_STATUS.equals(campaign.status())) {
                throw new DistributionRejectedException("Campaign " + request.campaignId() + " is "
                        + campaign.status());
            }
            if (!request.recordDate().isBefore(LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).plusDays(1))) {
                throw new InvalidRecordDateException("Record date must not be in the future");
            }
            Distribution distribution = new Distribution(ids.next(), request.campaignId(), request.amountMinor(), 0,
                    request.recordDate(), DistributionStatus.PREPARED, actorId, request.idempotencyKey(),
                    clock.instant().truncatedTo(ChronoUnit.MICROS));
            repository.insert(distribution);
            return new Created(distribution, true);
        });
    }

    public DistributionRepository.Summary get(UUID distributionId, UUID actorId, boolean admin) {
        DistributionRepository.Summary summary = repository.summary(distributionId)
                .orElseThrow(() -> new DistributionNotFoundException("Distribution " + distributionId));
        boolean owner = repository.campaign(summary.distribution().campaignId())
                .map(c -> c.issuerUserId().equals(actorId)).orElse(false);
        if (!admin && !owner) {
            throw new DistributionNotFoundException("Distribution " + distributionId);
        }
        return summary;
    }

    public int prepareRegisters() {
        return transactions.inTransaction(() -> {
            List<Distribution> prepared = repository.lockByStatus(DistributionStatus.PREPARED.name(), BATCH);
            for (Distribution distribution : prepared) {
                List<Holder> holders = register.holders(distribution.campaignId(), distribution.registerAsOf());
                if (holders.isEmpty()) {
                    log.warn("Distribution {} has an empty holder register", distribution.id());
                    repository.update(distribution.failed());
                    publish(distribution, "DistributionFailed", Map.of("reason", "empty-register"));
                    continue;
                }
                List<Payout> computed = LargestRemainderDistribution.distribute(distribution.id(),
                        distribution.totalAmountMinor(), holders);
                long shares = holders.stream().mapToLong(Holder::shares).sum();
                repository.insertRegister(distribution.id(), holders, computed);
                repository.update(distribution.paying(shares));
            }
            return prepared.size();
        });
    }

    public int payPending() {
        return transactions.inTransaction(() -> {
            List<Distribution> paying = repository.lockByStatus(DistributionStatus.PAYING.name(), BATCH);
            for (Distribution distribution : paying) {
                for (DistributionRepository.StoredPayout payout : repository.lockPending(distribution.id(), BATCH)) {
                    if (payout.amountMinor() > 0) {
                        payouts.pay(payout.idempotencyKey(), payout.holderId(), payout.amountMinor());
                    }
                    repository.markPaid(distribution.id(), payout.holderId(), clock.instant());
                    publish(distribution, "PayoutPaid", Map.of("holderId", payout.holderId(),
                            "amountMinor", payout.amountMinor()));
                }
                if (!repository.hasUnpaid(distribution.id())) {
                    long paid = repository.paidAmount(distribution.id());
                    if (paid == distribution.totalAmountMinor()) {
                        repository.update(distribution.completed(paid));
                        publish(distribution, "DistributionCompleted", Map.of("paidMinor", paid));
                    } else {
                        log.error("Distribution {} paid {} of {}", distribution.id(), paid,
                                distribution.totalAmountMinor());
                        repository.update(distribution.failed());
                        publish(distribution, "DistributionFailed", Map.of("reason", "sum-mismatch"));
                    }
                }
            }
            return paying.size();
        });
    }

    public boolean onCampaignStatusChanged(UUID messageId, UUID campaignId, UUID issuerUserId, String status) {
        return transactions.inTransaction(() -> {
            Instant now = clock.instant();
            if (!repository.markProcessed(CONSUMER_GROUP, messageId, now)) {
                return false;
            }
            repository.saveCampaign(campaignId, issuerUserId, status, now);
            return true;
        });
    }

    private void publish(Distribution distribution, String type, Map<String, Object> details) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("distributionId", distribution.id());
        payload.put("campaignId", distribution.campaignId());
        payload.putAll(details);
        events.publish("Distribution", distribution.id(), type, payload);
    }
}
