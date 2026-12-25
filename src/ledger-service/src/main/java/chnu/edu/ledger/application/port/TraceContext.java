package chnu.edu.ledger.application.port;

import java.util.function.Supplier;

public interface TraceContext {

    TraceContext NONE = new TraceContext() {
        @Override
        public String current() {
            return null;
        }

        @Override
        public <T> T continueTrace(String traceparent, String name, Supplier<T> action) {
            return action.get();
        }
    };

    String current();

    <T> T continueTrace(String traceparent, String name, Supplier<T> action);
}
