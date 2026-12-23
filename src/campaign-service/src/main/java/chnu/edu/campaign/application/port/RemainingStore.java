package chnu.edu.campaign.application.port;

import java.util.Map;
import java.util.UUID;

/** Вихідний порт сховища залишків кампаній (Redis, 2.7.4). */
public interface RemainingStore {

    enum ReserveResult { RESERVED, INSUFFICIENT, MISSING }

    /** Атомарне зменшення {@code campaign:{id}:remaining} і створення {@code reservation:{id}} з TTL 900 с. */
    ReserveResult reserve(UUID campaignId, UUID investmentId, UUID investorId, long amountMinor);

    void release(UUID campaignId, long amountMinor);

    void clearReservation(UUID investmentId);

    /** Встановлює залишок, лише якщо ключа ще немає. */
    void initialize(UUID campaignId, long remainingMinor);

    /** Поточний залишок або {@code null}, якщо ключа немає. */
    Long current(UUID campaignId);

    /** Живі резерви кампанії: ідентифікатор інвестиції → сума. */
    Map<UUID, Long> liveReservations(UUID campaignId);

    void adjust(UUID campaignId, long deltaMinor);
}
