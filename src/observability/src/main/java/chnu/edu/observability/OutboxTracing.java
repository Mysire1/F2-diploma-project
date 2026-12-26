package chnu.edu.observability;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

public class OutboxTracing {

    public static final String HEADER = "traceparent";

    private final Tracer tracer;
    private final Propagator propagator;

    public OutboxTracing(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    public String currentTraceparent() {
        TraceContext context = tracer.currentTraceContext().context();
        if (context == null) {
            return null;
        }
        Map<String, String> carrier = new HashMap<>();
        propagator.inject(context, carrier, Map::put);
        return carrier.get(HEADER);
    }

    public <T> T inSpan(String traceparent, String name, Supplier<T> action) {
        Span span = traceparent == null
                ? tracer.nextSpan().name(name)
                : propagator.extract(Map.of(HEADER, traceparent), Map::get).name(name).kind(Span.Kind.PRODUCER).start();
        if (traceparent == null) {
            span.start();
        }
        Tracer.SpanInScope scope = tracer.withSpan(span);
        try {
            return action.get();
        } catch (RuntimeException e) {
            span.error(e);
            throw e;
        } finally {
            scope.close();
            span.end();
        }
    }
}
