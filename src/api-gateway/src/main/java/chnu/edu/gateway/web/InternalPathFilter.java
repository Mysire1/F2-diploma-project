package chnu.edu.gateway.web;

import java.util.Locale;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
public class InternalPathFilter implements WebFilter, Ordered {

    private final ProblemWriter problems;

    public InternalPathFilter(ProblemWriter problems) {
        this.problems = problems;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 1;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (isInternal(exchange.getRequest().getPath().pathWithinApplication().value())) {
            return problems.write(exchange, HttpStatus.NOT_FOUND, "not-found", "Ресурс не знайдено");
        }
        return chain.filter(exchange);
    }

    static boolean isInternal(String path) {
        String normalized = path.replaceAll("/{2,}", "/").toLowerCase(Locale.ROOT);
        return normalized.equals("/internal") || normalized.startsWith("/internal/");
    }
}
