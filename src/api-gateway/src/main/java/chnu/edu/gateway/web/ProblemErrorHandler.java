package chnu.edu.gateway.web;

import java.net.ConnectException;
import java.util.concurrent.TimeoutException;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
@Order(-2)
public class ProblemErrorHandler implements ErrorWebExceptionHandler {

    static final String RETRY_AFTER_SECONDS = "30";

    private final ProblemWriter problems;

    public ProblemErrorHandler(ProblemWriter problems) {
        this.problems = problems;
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable error) {
        HttpStatus status = status(error);
        if (status == HttpStatus.SERVICE_UNAVAILABLE) {
            exchange.getResponse().getHeaders().set("Retry-After", RETRY_AFTER_SECONDS);
        }
        return problems.write(exchange, status, slug(status), title(status));
    }

    static HttpStatus status(Throwable error) {
        if (error instanceof ResponseStatusException e) {
            HttpStatus resolved = HttpStatus.resolve(e.getStatusCode().value());
            return resolved == null || resolved.is2xxSuccessful() ? HttpStatus.INTERNAL_SERVER_ERROR : resolved;
        }
        if (causedBy(error, ConnectException.class)) {
            return HttpStatus.SERVICE_UNAVAILABLE;
        }
        if (causedBy(error, TimeoutException.class)) {
            return HttpStatus.GATEWAY_TIMEOUT;
        }
        return HttpStatus.INTERNAL_SERVER_ERROR;
    }

    private static boolean causedBy(Throwable error, Class<? extends Throwable> type) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (type.isInstance(current)) {
                return true;
            }
        }
        return false;
    }

    private static String slug(HttpStatus status) {
        return switch (status) {
            case NOT_FOUND -> "not-found";
            case METHOD_NOT_ALLOWED -> "method-not-allowed";
            case PAYLOAD_TOO_LARGE -> "payload-too-large";
            case UNSUPPORTED_MEDIA_TYPE -> "unsupported-media-type";
            case BAD_REQUEST -> "bad-request";
            case SERVICE_UNAVAILABLE -> "service-unavailable";
            case GATEWAY_TIMEOUT -> "gateway-timeout";
            default -> status.is4xxClientError() ? "client-error" : "internal-error";
        };
    }

    private static String title(HttpStatus status) {
        return switch (status) {
            case NOT_FOUND -> "Ресурс не знайдено";
            case METHOD_NOT_ALLOWED -> "Метод не підтримується";
            case PAYLOAD_TOO_LARGE -> "Тіло запиту перевищує 16 КіБ";
            case SERVICE_UNAVAILABLE -> "Сервіс тимчасово недоступний";
            case GATEWAY_TIMEOUT -> "Сервіс не відповів вчасно";
            case INTERNAL_SERVER_ERROR -> "Внутрішня помилка";
            default -> "Некоректний запит";
        };
    }
}
