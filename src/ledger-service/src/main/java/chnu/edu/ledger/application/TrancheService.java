package chnu.edu.ledger.application;

import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.ledger.application.port.EventPublisher;
import chnu.edu.ledger.application.port.LedgerRepository;
import chnu.edu.ledger.application.port.ProcessedMessages;
import chnu.edu.ledger.application.port.TrancheRepository;
import chnu.edu.ledger.application.port.TransactionRunner;
import chnu.edu.ledger.domain.Account;
import chnu.edu.ledger.domain.AccountType;
import chnu.edu.ledger.domain.EntryType;
import chnu.edu.ledger.domain.JournalEntry;
import chnu.edu.ledger.domain.OwnerType;
import chnu.edu.ledger.domain.TranchePolicy;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class TrancheService {

    public static final String CONSUMER = "ledger-service-tranches";

    private static final Logger log = LoggerFactory.getLogger(TrancheService.class);

    private final LedgerRepository ledger;
    private final TrancheRepository tranches;
    private final ProcessedMessages processed;
    private final EventPublisher events;
    private final TransactionRunner transactions;
    private final UuidV7Generator ids;
    private final Clock clock;

    public TrancheService(LedgerRepository ledger, TrancheRepository tranches, ProcessedMessages processed,
                          EventPublisher events, TransactionRunner transactions, UuidV7Generator ids, Clock clock) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.tranches = Objects.requireNonNull(tranches, "tranches");
        this.processed = Objects.requireNonNull(processed, "processed");
        this.events = Objects.requireNonNull(events, "events");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public record StageApproved(UUID campaignId, UUID stageId, UUID issuerUserId, int cumulativeTrancheBp) {
    }

    public boolean release(UUID messageId, StageApproved stage) {
        return transactions.inTransaction(() -> {
            Instant now = clock.instant();
            if (!processed.markProcessed(CONSUMER, messageId, now) || tranches.exists(stage.stageId())) {
                return false;
            }
            Account escrow = ledger.lockAccount(stage.campaignId(), AccountType.ESCROW, null).orElse(null);
            if (escrow == null) {
                log.warn("Stage {} approved, but campaign {} has no escrow account", stage.stageId(),
                        stage.campaignId());
                return false;
            }
            long released = tranches.releasedAmount(escrow.id());
            long amount = TranchePolicy.amount(escrow.balance(), released, stage.cumulativeTrancheBp());
            if (amount == 0) {
                log.warn("Stage {} approved with nothing left to release", stage.stageId());
                return false;
            }
            Account issuerCash = ledger.lockOrCreateAccount(stage.issuerUserId(), OwnerType.ISSUER, AccountType.CASH,
                    null);
            JournalEntry entry = JournalEntry.transfer(ids.next(), EntryType.TRANCHE_RELEASE, stage.stageId(),
                    "tranche:" + stage.stageId(), escrow, issuerCash, amount);
            ledger.record(entry, List.of(escrow.apply(-amount), issuerCash.apply(amount)));
            tranches.insertReleased(ids.next(), stage.campaignId(), stage.stageId(), escrow.id(), amount, entry.id(),
                    now);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("campaignId", stage.campaignId());
            payload.put("stageId", stage.stageId());
            payload.put("issuerUserId", stage.issuerUserId());
            payload.put("amountMinor", amount);
            payload.put("entryId", entry.id());
            events.publish("WorkStage", stage.stageId(), "TrancheReleased", payload);
            return true;
        });
    }

    public List<TrancheRepository.Holding> holders(UUID instrumentId, Instant asOf) {
        return tranches.holders(instrumentId, asOf);
    }
}
