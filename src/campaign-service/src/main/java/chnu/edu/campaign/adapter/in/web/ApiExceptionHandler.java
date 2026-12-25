package chnu.edu.campaign.adapter.in.web;

import chnu.edu.campaign.application.ServiceUnavailableException;
import chnu.edu.campaign.domain.DomainException;
import chnu.edu.common.problem.ProblemDetails;
import chnu.edu.common.problem.ProblemDetails.FieldError;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final ProblemResponses problems;

    public ApiExceptionHandler(ProblemResponses problems) {
        this.problems = problems;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetails> invalidBody(MethodArgumentNotValidException e, HttpServletRequest request) {
        return bad(request, e.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldError(error.getField(), String.valueOf(error.getDefaultMessage()))).toList());
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ProblemDetails> invalidParameters(HandlerMethodValidationException e, HttpServletRequest request) {
        return bad(request, e.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream().map(error -> new FieldError(
                        name(result.getMethodParameter()), String.valueOf(error.getDefaultMessage()))))
                .toList());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MissingRequestHeaderException.class,
        MethodArgumentTypeMismatchException.class, HttpMediaTypeNotSupportedException.class})
    ResponseEntity<ProblemDetails> malformed(Exception e, HttpServletRequest request) {
        return bad(request, List.of());
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ProblemDetails> forbidden(AccessDeniedException e, HttpServletRequest request) {
        return entity(request, HttpStatus.FORBIDDEN, "forbidden", "Роль користувача не дозволяє операцію", null);
    }

    @ExceptionHandler(DomainException.class)
    ResponseEntity<ProblemDetails> domain(DomainException e, HttpServletRequest request) {
        return switch (e.kind()) {
            case FORBIDDEN -> entity(request, HttpStatus.FORBIDDEN, e.slug(), "Операція заборонена", null);
            case NOT_FOUND -> entity(request, HttpStatus.NOT_FOUND, e.slug(), "Ресурс не знайдено", null);
            case CONFLICT -> entity(request, HttpStatus.CONFLICT, e.slug(), "Конфлікт стану", null);
            case UNPROCESSABLE -> entity(request, HttpStatus.UNPROCESSABLE_CONTENT, e.slug(),
                    "Порушення бізнес-правила", e.getMessage());
            case INVALID -> bad(request, List.of(new FieldError(e.slug(), e.getMessage())));
        };
    }

    @ExceptionHandler({ServiceUnavailableException.class, DataAccessResourceFailureException.class,
        TransientDataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<ProblemDetails> unavailable(Exception e, HttpServletRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, "30");
        return problems.entity(request, HttpStatus.SERVICE_UNAVAILABLE, "service-unavailable",
                "Сервіс тимчасово недоступний. Кошти не списано", null, List.of(), headers);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetails> internal(Exception e, HttpServletRequest request) {
        log.error("Unhandled exception for {} {}", request.getMethod(), request.getRequestURI(), e);
        return entity(request, HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "Внутрішня помилка", null);
    }

    private ResponseEntity<ProblemDetails> bad(HttpServletRequest request, List<FieldError> errors) {
        return problems.entity(request, HttpStatus.BAD_REQUEST, "validation-error", "Некоректний запит", null,
                errors, HttpHeaders.EMPTY);
    }

    private ResponseEntity<ProblemDetails> entity(HttpServletRequest request, HttpStatus status, String slug,
                                                  String title, String detail) {
        return problems.entity(request, status, slug, title, detail, List.of(), HttpHeaders.EMPTY);
    }

    private static String name(MethodParameter parameter) {
        RequestHeader header = parameter.getParameterAnnotation(RequestHeader.class);
        return header != null && !header.value().isEmpty() ? header.value() : String.valueOf(parameter.getParameterName());
    }
}
