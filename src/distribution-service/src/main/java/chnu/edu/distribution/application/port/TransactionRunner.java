package chnu.edu.distribution.application.port;

import java.util.function.Supplier;

@FunctionalInterface
public interface TransactionRunner {

    <T> T inTransaction(Supplier<T> work);
}
