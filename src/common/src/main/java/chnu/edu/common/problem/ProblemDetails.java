package chnu.edu.common.problem;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Відповідь про помилку у форматі RFC 9457 (Problem Details), схема {@code ProblemDetails}
 * з {@code docs/api/openapi.yaml}; SRS-NFR-SEC-05.
 *
 * <p>Клас не залежить від Spring: сервіси серіалізують його Jackson з media type
 * {@value #MEDIA_TYPE}. Стек викликів і внутрішні деталі в полях не передаються.
 */
public record ProblemDetails(
        String type,
        String title,
        int status,
        String detail,
        String instance,
        String traceId,
        List<FieldError> errors) {

    public static final String MEDIA_TYPE = "application/problem+json";
    public static final String TYPE_BASE = "https://api.crowdinvest.local/problems/";

    private static final Pattern TRACE_ID = Pattern.compile("^[0-9a-f]{32}$");
    private static final Pattern SLUG = Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*$");

    public ProblemDetails {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(title, "title");
        // EXCEPTION handler
        if (status < 400 || status > 599) {
            throw new IllegalArgumentException("Problem status must be 4xx or 5xx, was " + status);
        }
        if (traceId != null && !TRACE_ID.matcher(traceId).matches()) {
            throw new IllegalArgumentException("traceId must be a W3C trace-id (32 lowercase hex chars)");
        }
        errors = errors == null ? List.of() : List.copyOf(errors);
    }

    /** Створює проблему з типом {@code TYPE_BASE + slug}, наприклад {@code insufficient-remaining}. */
    public static ProblemDetails of(String slug, String title, int status) {
        if (slug == null || !SLUG.matcher(slug).matches()) {
            throw new IllegalArgumentException("Problem type slug must be kebab-case, was " + slug);
        }
        return new ProblemDetails(TYPE_BASE + slug, title, status, null, null, null, List.of());
    }

    public ProblemDetails withDetail(String newDetail) {
        return new ProblemDetails(type, title, status, newDetail, instance, traceId, errors);
    }

    public ProblemDetails withInstance(String newInstance) {
        return new ProblemDetails(type, title, status, detail, newInstance, traceId, errors);
    }

    public ProblemDetails withTraceId(String newTraceId) {
        return new ProblemDetails(type, title, status, detail, instance, newTraceId, errors);
    }

    public ProblemDetails withErrors(List<FieldError> newErrors) {
        return new ProblemDetails(type, title, status, detail, instance, traceId, newErrors);
    }

    /** Помилка валідації окремого поля (для відповіді 400). */
    public record FieldError(String field, String message) {
        public FieldError {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(message, "message");
        }
    }
}
