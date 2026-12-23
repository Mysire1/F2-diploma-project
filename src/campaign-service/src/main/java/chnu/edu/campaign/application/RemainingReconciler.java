package chnu.edu.campaign.application;

import chnu.edu.campaign.application.port.CampaignRepository;
import chnu.edu.campaign.application.port.RemainingStore;
import chnu.edu.campaign.domain.Campaign;
import chnu.edu.campaign.domain.Investment;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Звірка залишків кампаній у Redis з Campaign DB — джерелом істини (2.7.4, EF-01C). Очікуваний залишок:
 * {@code target − Σ інвестицій, що утримують залишок − Σ живих резервів без такої інвестиції}. Щоб не
 * конфліктувати із запитами в дорозі, корекція застосовується лише тоді, коли та сама розбіжність
 * спостерігається у двох послідовних запусках.
 */
public final class RemainingReconciler {

    private final CampaignRepository repository;
    private final RemainingStore remaining;
    private final Map<UUID, Long> previousDelta = new HashMap<>();

    public RemainingReconciler(CampaignRepository repository, RemainingStore remaining) {
        this.repository = repository;
        this.remaining = remaining;
    }

    /** @return кількість виправлених кампаній */
    public synchronized int reconcile() {
        int corrected = 0;
        for (Campaign campaign : repository.fundraisingCampaigns()) {
            long inFlight = 0;
            for (Map.Entry<UUID, Long> reservation : remaining.liveReservations(campaign.id()).entrySet()) {
                boolean held = repository.findInvestment(reservation.getKey())
                        .map(Investment::status).map(status -> status.holdsRemaining()).orElse(false);
                if (!held) {
                    inFlight += reservation.getValue();
                }
            }
            long expected = campaign.targetAmountMinor() - repository.heldAmount(campaign.id()) - inFlight;
            Long current = remaining.current(campaign.id());
            if (current == null) {
                remaining.initialize(campaign.id(), expected);
                corrected++;
                continue;
            }
            long delta = expected - current;
            Long previous = previousDelta.put(campaign.id(), delta);
            if (delta != 0 && previous != null && previous == delta) {
                remaining.adjust(campaign.id(), delta);
                previousDelta.remove(campaign.id());
                corrected++;
            }
        }
        return corrected;
    }
}
