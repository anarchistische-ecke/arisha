package ru.vzljot.platform.integration;

import java.util.function.Supplier;
import ru.vzljot.platform.common.ApiException;

/** Scheduled reads only. Run inside the bounded capture worker. */
public final class VzljotSqlAdmission {
    private VzljotSqlAdmission() {}

    // FULL inventory and pilot capture share a single local SQL slot. Only a refusal
    // before connection acquisition is safe to retry, within the original capture deadline.
    public static <T> T capture(Supplier<T> source, Supplier<ApiException> interrupted) {
        for (int retries = 0; ; retries++) {
            if (Thread.currentThread().isInterrupted()) throw interrupted.get();
            try {
                return source.get();
            } catch (ApiException failure) {
                if (!"VZLJOT_READ_BUSY".equals(failure.code()) || retries >= 20) throw failure;
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                throw interrupted.get();
            }
        }
    }
}
