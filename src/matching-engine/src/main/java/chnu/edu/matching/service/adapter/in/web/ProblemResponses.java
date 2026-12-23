package chnu.edu.matching.service.adapter.in.web;

import chnu.edu.common.problem.ProblemDetails;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/** Формування відповідей RFC 9457 (Problem Details) з {@code traceId} без внутрішніх деталей (SRS-NFR-SEC-05). */
@Component
public class ProblemResponses {

    private static final Pattern TRACEPARENT = Pattern.compile("^[0-9a-f]{2}-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}$");
    private static final MediaType PROBLEM_JSON = MediaType.parseMediaType(ProblemDetails.MEDIA_TYPE);

    private final ObjectMapper objectMapper;

    public ProblemResponses(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public ResponseEntity<ProblemDetails> entity(HttpServletRequest request, HttpStatus status, String slug,
                                                 String title, String detail, List<ProblemDetails.FieldError> errors,
                                                 HttpHeaders headers) {
        ProblemDetails problem = problem(request, status, slug, title, detail, errors);
        return ResponseEntity.status(status).headers(headers).contentType(PROBLEM_JSON).body(problem);
    }

    public void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status, String slug,
                      String title) throws IOException {
        response.setStatus(status.value());
        response.setContentType(ProblemDetails.MEDIA_TYPE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getOutputStream(), problem(request, status, slug, title, null, List.of()));
    }

    private static ProblemDetails problem(HttpServletRequest request, HttpStatus status, String slug, String title,
                                          String detail, List<ProblemDetails.FieldError> errors) {
        return ProblemDetails.of(slug, title, status.value())
                .withDetail(detail)
                .withInstance(request.getRequestURI())
                .withTraceId(traceId(request.getHeader("traceparent")))
                .withErrors(errors);
    }

    private static String traceId(String traceparent) {
        if (traceparent == null) {
            return null;
        }
        Matcher matcher = TRACEPARENT.matcher(traceparent.trim());
        return matcher.matches() ? matcher.group(1) : null;
    }
}
