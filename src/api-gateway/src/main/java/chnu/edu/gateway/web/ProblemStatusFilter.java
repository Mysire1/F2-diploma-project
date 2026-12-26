package chnu.edu.gateway.web;

import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
public class ProblemStatusFilter implements WebFilter, Ordered {

    static final String RETRY_AFTER_SECONDS = "1";

    private static final Map<HttpStatus, String[]> PROBLEMS = Map.of(
            HttpStatus.CONTENT_TOO_LARGE, new String[] {"payload-too-large", "Тіло запиту перевищує 16 КіБ"},
            HttpStatus.TOO_MANY_REQUESTS, new String[] {"too-many-requests", "Перевищено ліміт частоти запитів"});

    private final ProblemWriter problems;

    public ProblemStatusFilter(ProblemWriter problems) {
        this.problems = problems;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 2;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpResponse original = exchange.getResponse();
        ServerHttpResponseDecorator decorated = new ServerHttpResponseDecorator(original) {
            @Override
            public Mono<Void> setComplete() {
                HttpStatusCode code = getStatusCode();
                HttpStatus status = code == null ? null : HttpStatus.resolve(code.value());
                String[] problem = status == null ? null : PROBLEMS.get(status);
                if (problem == null || isCommitted()) {
                    return super.setComplete();
                }
                getHeaders().remove("errorMessage");
                if (status == HttpStatus.TOO_MANY_REQUESTS) {
                    getHeaders().set("Retry-After", RETRY_AFTER_SECONDS);
                }
                return problems.write(exchange, getDelegate(), status, problem[0], problem[1]);
            }
        };
        return chain.filter(exchange.mutate().response(decorated).build());
    }
}
