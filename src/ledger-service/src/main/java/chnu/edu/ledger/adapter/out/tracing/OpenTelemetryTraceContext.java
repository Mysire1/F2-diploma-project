package chnu.edu.ledger.adapter.out.tracing;

import chnu.edu.ledger.application.port.TraceContext;
import chnu.edu.observability.OutboxTracing;
import java.util.function.Supplier;

public class OpenTelemetryTraceContext implements TraceContext {

    private final OutboxTracing tracing;

    public OpenTelemetryTraceContext(OutboxTracing tracing) {
        this.tracing = tracing;
    }

    @Override
    public String current() {
        return tracing.currentTraceparent();
    }

    @Override
    public <T> T continueTrace(String traceparent, String name, Supplier<T> action) {
        return tracing.inSpan(traceparent, name, action);
    }
}
