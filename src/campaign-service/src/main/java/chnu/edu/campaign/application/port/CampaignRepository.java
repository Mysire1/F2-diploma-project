package chnu.edu.campaign.application.port;

import chnu.edu.campaign.domain.Campaign;
import chnu.edu.campaign.domain.CampaignStatus;
import chnu.edu.campaign.domain.Investment;
import chnu.edu.campaign.domain.InvestmentStatus;
import chnu.edu.campaign.domain.WorkStage;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Вихідний порт Campaign DB (2.7.1). Методи {@code lock*} блокують рядок до кінця транзакції. */
public interface CampaignRepository {

    Optional<Campaign> findCampaign(UUID campaignId);

    Optional<Campaign> lockCampaign(UUID campaignId);

    void insertCampaign(Campaign campaign, Instant now);

    void updateCampaignStatus(Campaign.Transition transition);

    List<Campaign> fundraisingCampaigns();

    Optional<WorkStage> lockStage(UUID campaignId, UUID stageId);

    void insertStage(WorkStage stage);

    void updateStage(WorkStage stage);

    Optional<Investment> findInvestmentByKey(UUID investorId, String idempotencyKey);

    Optional<Investment> findInvestment(UUID investmentId);

    Optional<Investment> lockInvestment(UUID investmentId);

    void insertInvestment(Investment investment);

    void updateInvestment(Investment investment);

    /** Сторінка інвестицій власника за {@code (createdAt DESC, id DESC)}, починаючи після {@code after}. */
    List<Investment> listInvestments(UUID investorId, InvestmentStatus status, PageKey after, int limit);

    /** Сума інвестицій кампанії, що утримують залишок: RESERVED, PAYMENT_PENDING, CONFIRMED. */
    long heldAmount(UUID campaignId);

    long confirmedAmount(UUID campaignId);

    /** Ідемпотентний споживач: {@code false}, якщо повідомлення вже оброблено. */
    boolean markProcessed(String consumerGroup, UUID messageId, Instant now);

    /** Позиція курсорної пагінації. */
    record PageKey(Instant createdAt, UUID id) {
    }
}
