package chnu.edu.campaign.domain;

/**
 * Порушення бізнес-правила з кодом проблеми (slug типу Problem Details) і категорією, що визначає код HTTP
 * відповіді згідно з {@code openapi.yaml}.
 */
public class DomainException extends RuntimeException {

    /** Категорія порушення: 403, 404, 409 або 422. */
    public enum Kind { FORBIDDEN, NOT_FOUND, CONFLICT, UNPROCESSABLE, INVALID }

    private final Kind kind;
    private final String slug;

    public DomainException(Kind kind, String slug, String message) {
        super(message);
        this.kind = kind;
        this.slug = slug;
    }

    public Kind kind() {
        return kind;
    }

    public String slug() {
        return slug;
    }
}
