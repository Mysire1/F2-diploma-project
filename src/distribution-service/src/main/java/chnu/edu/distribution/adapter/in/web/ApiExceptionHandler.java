package chnu.edu.distribution.adapter.in.web;

import chnu.edu.common.problem.ProblemDetails;
import chnu.edu.common.problem.ProblemDetails.FieldError;
import chnu.edu.distribution.application.DependencyUnavailableException;
import chnu.edu.distribution.application.DistributionNotFoundException;
import chnu.edu.distribution.application.DistributionRejectedException;
import chnu.edu.distribution.application.InvalidRecordDateException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
    ResponseEntity<ProblemDetails> invalid(MethodArgumentNotValidException e, HttpServletRequest request) {
        List<FieldError> errors = e.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldError(error.getField(), String.valueOf(error.getDefaultMessage())))
                .toList();
        return entity(request, HttpStatus.BAD_REQUEST, "validation-error", "Некоректний запит", errors);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
        HttpMediaTypeNotSupportedException.class, MissingRequestHeaderException.class})
    ResponseEntity<ProblemDetails> malformed(Exception e, HttpServletRequest request) {
        return entity(request, HttpStatus.BAD_REQUEST, "validation-error", "Некоректний запит", List.of());
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ProblemDetails> forbidden(AccessDeniedException e, HttpServletRequest request) {
        return entity(request, HttpStatus.FORBIDDEN, "forbidden", "Роль не дозволяє операцію", List.of());
    }

    @ExceptionHandler(DistributionNotFoundException.class)
    ResponseEntity<ProblemDetails> notFound(DistributionNotFoundException e, HttpServletRequest request) {
        return entity(request, HttpStatus.NOT_FOUND, "not-found", "Кампанію або розподіл не знайдено", List.of());
    }

    @ExceptionHandler(DistributionRejectedException.class)
    ResponseEntity<ProblemDetails> conflict(DistributionRejectedException e, HttpServletRequest request) {
        return entity(request, HttpStatus.CONFLICT, "campaign-not-in-distribution",
                "Кампанія не перебуває на етапі розподілу прибутку", List.of());
    }

    @ExceptionHandler(InvalidRecordDateException.class)
    ResponseEntity<ProblemDetails> unprocessable(InvalidRecordDateException e, HttpServletRequest request) {
        return entity(request, HttpStatus.UNPROCESSABLE_CONTENT, "invalid-record-date",
                "Дата фіксації реєстру не може бути в майбутньому", List.of());
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ProblemDetails> invalidParameters(HandlerMethodValidationException e,
                                                     HttpServletRequest request) {
        return entity(request, HttpStatus.BAD_REQUEST, "validation-error", "Некоректний запит", List.of());
    }

    @ExceptionHandler({CannotCreateTransactionException.class, TransientDataAccessException.class,
        DataAccessResourceFailureException.class, DependencyUnavailableException.class})
    ResponseEntity<ProblemDetails> unavailable(Exception e, HttpServletRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, "5");
        return problems.entity(request, HttpStatus.SERVICE_UNAVAILABLE, "service-unavailable",
                "Сервіс тимчасово недоступний", null, List.of(), headers);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetails> internal(Exception e, HttpServletRequest request) {
        log.error("Unhandled exception for {} {}", request.getMethod(), request.getRequestURI(), e);
        return entity(request, HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "Внутрішня помилка", List.of());
    }

    private ResponseEntity<ProblemDetails> entity(HttpServletRequest request, HttpStatus status, String slug,
                                                  String title, List<FieldError> errors) {
        return problems.entity(request, status, slug, title, null, errors, HttpHeaders.EMPTY);
    }
}
