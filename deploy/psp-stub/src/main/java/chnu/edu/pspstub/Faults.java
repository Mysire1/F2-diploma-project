package chnu.edu.pspstub;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

public final class Faults {

    private final AtomicReference<PspProperties.FaultSettings> current;

    Faults(PspProperties.FaultSettings initial) {
        this.current = new AtomicReference<>(initial);
    }

    public PspProperties.FaultSettings current() {
        return current.get();
    }

    public void set(PspProperties.FaultSettings settings) {
        current.set(settings);
    }

    Duration createDelay() {
        return current.get().createDelay();
    }

    boolean createFailure() {
        return current.get().createFailure();
    }

    boolean dropWebhooks() {
        return current.get().dropWebhooks();
    }

    boolean ignoreCancel() {
        return current.get().ignoreCancel();
    }
}
