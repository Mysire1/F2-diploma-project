package chnu.edu.campaign.domain;

public class DomainException extends RuntimeException {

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
