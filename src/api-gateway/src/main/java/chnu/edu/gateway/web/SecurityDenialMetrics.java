package chnu.edu.gateway.web;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.regex.Pattern;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
public class SecurityDenialMetrics implements WebFilter, Ordered {

    static final String METRIC = "gateway.security.denials";
    private static final Pattern IDENTIFIER = Pattern.compile(
            ".*/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}(/.*)?$");

    private final MeterRegistry registry;

    public SecurityDenialMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 3;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (!IDENTIFIER.matcher(exchange.getRequest().getPath().value()).matches()) {
            return chain.filter(exchange);
        }
        return chain.filter(exchange).then(Mono.defer(() -> exchange.getPrincipal()
                .doOnNext(principal -> count(exchange.getResponse().getStatusCode(), principal.getName()))
                .then()));
    }

    void count(HttpStatusCode status, String subject) {
        if (status != null && (status.value() == 403 || status.value() == 404)) {
            Counter.builder(METRIC)
                    .description("Responses 403 and 404 on identifier endpoints, by subject")
                    .tag("sub", subject)
                    .register(registry)
                    .increment();
        }
    }
}
