package chnu.edu.matching.service.application.order;

/** Порушення правил заявки, які не виражаються Bean Validation (наприклад, ціна залежно від типу); API — 400. */
public class InvalidOrderException extends RuntimeException {

    private final String field;

    public InvalidOrderException(String field, String message) {
        super(message);
        this.field = field;
    }

    public String field() {
        return field;
    }
}
