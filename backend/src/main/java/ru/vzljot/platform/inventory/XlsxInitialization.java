package ru.vzljot.platform.inventory;

import java.io.OutputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/** Initialize POI schemas/fonts before context refresh starts scheduled workers.
 * The ordinary writer closes/disposes its temporary files; no job or source
 * record is created. Startup fails if the configured XLSX path is unusable. */
@Component
class XlsxInitialization implements InitializingBean {
    @Override public void afterPropertiesSet() throws Exception {
        long started = System.nanoTime();
        DeviceInventoryWorkbook.write(List.of(), Instant.EPOCH, "", OutputStream.nullOutputStream(),
                count -> {}, Map.of());
        LoggerFactory.getLogger(XlsxInitialization.class).info("XLSX generation initialized elapsedMs={}",
                java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
    }
}
