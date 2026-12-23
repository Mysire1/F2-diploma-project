package chnu.edu.campaign.application;

import chnu.edu.campaign.application.port.CampaignRepository;
import chnu.edu.campaign.application.port.CampaignRepository.PageKey;
import chnu.edu.campaign.domain.DomainException;
import chnu.edu.campaign.domain.Investment;
import chnu.edu.campaign.domain.InvestmentStatus;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Читання інвестицій (API-REQ-02, API-REQ-03): лише власні інвестиції за claim {@code sub}; чужа — 404
 * (захист від BOLA, 2.4.3). Курсор — непрозоре кодування {@code (createdAt, id)} останнього елемента.
 */
public final class InvestmentQueries {

    private final CampaignRepository repository;

    public InvestmentQueries(CampaignRepository repository) {
        this.repository = repository;
    }

    public record Page(List<Investment> items, String nextCursor) {
    }

    public Investment get(UUID principal, boolean admin, UUID investmentId) {
        return repository.findInvestment(investmentId)
                .filter(investment -> admin || investment.investorId().equals(principal))
                .orElseThrow(() -> new DomainException(DomainException.Kind.NOT_FOUND, "investment-not-found",
                        "Investment " + investmentId + " not found"));
    }

    public Page list(UUID investorId, InvestmentStatus status, String cursor, int limit) {
        PageKey after = cursor == null ? null : decode(cursor);
        List<Investment> rows = repository.listInvestments(investorId, status, after, limit + 1);
        if (rows.size() <= limit) {
            return new Page(rows, null);
        }
        List<Investment> items = rows.subList(0, limit);
        Investment last = items.getLast();
        return new Page(List.copyOf(items), encode(new PageKey(last.createdAt(), last.id())));
    }

    static String encode(PageKey key) {
        ByteBuffer buffer = ByteBuffer.allocate(28)
                .putLong(key.createdAt().getEpochSecond())
                .putInt(key.createdAt().getNano())
                .putLong(key.id().getMostSignificantBits())
                .putLong(key.id().getLeastSignificantBits());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buffer.array());
    }

    static PageKey decode(String cursor) {
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(cursor);
            if (bytes.length != 28) {
                throw new IllegalArgumentException("Wrong cursor length");
            }
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            Instant createdAt = Instant.ofEpochSecond(buffer.getLong(), buffer.getInt());
            return new PageKey(createdAt, new UUID(buffer.getLong(), buffer.getLong()));
        } catch (IllegalArgumentException e) {
            throw new DomainException(DomainException.Kind.INVALID, "invalid-cursor", "Malformed cursor");
        }
    }
}
