package chnu.edu.gateway.web;

import chnu.edu.common.problem.ProblemDetails;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
public class ProblemWriter {

    static final MediaType PROBLEM_JSON = MediaType.parseMediaType(ProblemDetails.MEDIA_TYPE);

    private final ObjectMapper objectMapper;

    public ProblemWriter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Mono<Void> write(ServerWebExchange exchange, HttpStatus status, String slug, String title) {
        return write(exchange, exchange.getResponse(), status, slug, title);
    }

    Mono<Void> write(ServerWebExchange exchange, ServerHttpResponse response, HttpStatus status, String slug,
                     String title) {
        if (response.isCommitted()) {
            return Mono.empty();
        }
        response.setStatusCode(status);
        response.getHeaders().setContentType(PROBLEM_JSON);
        DataBuffer body = response.bufferFactory().wrap(serialize(problem(exchange, status, slug, title)));
        return response.writeWith(Mono.just(body));
    }

    byte[] serialize(ProblemDetails problem) {
        try {
            return objectMapper.writeValueAsBytes(problem);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Problem Details cannot be serialized", e);
        }
    }

    static ProblemDetails problem(ServerWebExchange exchange, HttpStatus status, String slug, String title) {
        return ProblemDetails.of(slug, title, status.value())
                .withInstance(exchange.getRequest().getPath().value())
                .withTraceId(exchange.getAttribute(TraceparentFilter.TRACE_ID));
    }
}
