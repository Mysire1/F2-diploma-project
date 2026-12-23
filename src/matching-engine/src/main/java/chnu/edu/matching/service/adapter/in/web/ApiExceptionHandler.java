package chnu.edu.matching.service.adapter.in.web;

import chnu.edu.common.problem.ProblemDetails;
import chnu.edu.common.problem.ProblemDetails.FieldError;
import chnu.edu.matching.service.application.order.DependencyUnavailableException;
import chnu.edu.matching.service.application.order.InsufficientFundsException;
import chnu.edu.matching.service.application.order.InvalidOrderException;
import chnu.edu.matching.service.application.order.OrderNotActiveException;
import chnu.edu.matching.service.application.order.OrderNotFoundException;
import chnu.edu.matching.service.config.MatchingProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Перетворює винятки на відповіді Problem Details з кодами {@code openapi.yaml}; стек викликів і
 * повідомлення внутрішніх винятків назовні не передаються (SRS-NFR-SEC-05).
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final ProblemResponses problems;
    private final int retryAfterSeconds;

    public ApiExceptionHandler(ProblemResponses problems, MatchingProperties properties) {
        this.problems = problems;
        this.retryAfterSeconds = properties.api().retryAfterSeconds();
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetails> invalidBody(MethodArgumentNotValidException e, HttpServletRequest request) {
        List<FieldError> errors = e.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldError(error.getField(), String.valueOf(error.getDefaultMessage())))
                .toList();
        return badRequest(request, errors);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ProblemDetails> invalidParameters(HandlerMethodValidationException e, HttpServletRequest request) {
        List<FieldError> errors = e.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream().map(error -> new FieldError(
                        parameterName(result.getMethodParameter()), String.valueOf(error.getDefaultMessage()))))
                .toList();
        return badRequest(request, errors);
    }

    @ExceptionHandler(InvalidOrderException.class)
    ResponseEntity<ProblemDetails> invalidOrder(InvalidOrderException e, HttpServletRequest request) {
        return badRequest(request, List.of(new FieldError(e.field(), e.getMessage())));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MissingRequestHeaderException.class,
        MethodArgumentTypeMismatchException.class, HttpMediaTypeNotSupportedException.class})
    ResponseEntity<ProblemDetails> malformed(Exception e, HttpServletRequest request) {
        return badRequest(request, List.of());
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ProblemDetails> forbidden(AccessDeniedException e, HttpServletRequest request) {
        return problems.entity(request, HttpStatus.FORBIDDEN, "forbidden", "Роль користувача не дозволяє операцію",
                null, List.of(), HttpHeaders.EMPTY);
    }

    @ExceptionHandler(OrderNotFoundException.class)
    ResponseEntity<ProblemDetails> notFound(OrderNotFoundException e, HttpServletRequest request) {
        return problems.entity(request, HttpStatus.NOT_FOUND, "order-not-found", "Заявку не знайдено", null,
                List.of(), HttpHeaders.EMPTY);
    }

    @ExceptionHandler(OrderNotActiveException.class)
    ResponseEntity<ProblemDetails> notActive(OrderNotActiveException e, HttpServletRequest request) {
        return problems.entity(request, HttpStatus.CONFLICT, "order-not-active",
                "Заявку вже виконано або скасовано", null, List.of(), HttpHeaders.EMPTY);
    }

    @ExceptionHandler(InsufficientFundsException.class)
    ResponseEntity<ProblemDetails> insufficientFunds(InsufficientFundsException e, HttpServletRequest request) {
        return problems.entity(request, HttpStatus.UNPROCESSABLE_ENTITY, "insufficient-funds",
                "Недостатньо коштів або часток для заявки", null, List.of(), HttpHeaders.EMPTY);
    }

    @ExceptionHandler(DependencyUnavailableException.class)
    ResponseEntity<ProblemDetails> unavailable(DependencyUnavailableException e, HttpServletRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        return problems.entity(request, HttpStatus.SERVICE_UNAVAILABLE, "service-unavailable",
                "Сервіс тимчасово недоступний. Заявку не подано", null, List.of(), headers);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetails> internal(Exception e, HttpServletRequest request) {
        log.error("Unhandled exception for {} {}", request.getMethod(), request.getRequestURI(), e);
        return problems.entity(request, HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "Внутрішня помилка",
                null, List.of(), HttpHeaders.EMPTY);
    }

    private ResponseEntity<ProblemDetails> badRequest(HttpServletRequest request, List<FieldError> errors) {
        return problems.entity(request, HttpStatus.BAD_REQUEST, "validation-error", "Некоректний запит", null,
                errors, HttpHeaders.EMPTY);
    }

    private static String parameterName(MethodParameter parameter) {
        RequestHeader header = parameter.getParameterAnnotation(RequestHeader.class);
        if (header != null && !header.value().isEmpty()) {
            return header.value();
        }
        return String.valueOf(parameter.getParameterName());
    }
}
