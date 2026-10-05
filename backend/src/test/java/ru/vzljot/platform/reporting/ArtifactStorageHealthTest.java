package ru.vzljot.platform.reporting;

import static org.assertj.core.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.health.contributor.Status;

class ArtifactStorageHealthTest {
    @TempDir Path root;

    ArtifactStorageHealthIndicator indicator(long minimum) {
        return new ArtifactStorageHealthIndicator(new ArtifactStorage(
                new ExportProperties(root.resolve("artifacts").toString(), 30), Clock.systemUTC()), minimum);
    }

    @Test void concurrentProbesPublishReadAndCleanWithoutTouchingExports() throws Exception {
        var health = indicator(0);
        assertThat(health.health().getStatus()).isEqualTo(Status.UP);
        var existing = root.resolve("artifacts/readings/keep.csv");
        Files.writeString(existing, "existing export");
        try (var executor = Executors.newFixedThreadPool(4)) {
            var tasks = IntStream.range(0, 12).mapToObj(i -> executor.submit(() -> { return health.health(); })).toList();
            for (var task : tasks) assertThat(task.get().getStatus()).isEqualTo(Status.UP);
        }
        try (var paths = Files.walk(root)) {
            assertThat(paths.filter(Files::isRegularFile).toList()).containsExactly(existing);
        }
        assertThat(Files.readString(existing)).isEqualTo("existing export");
    }

    @Test void lowSpaceFailsWithoutLeakingPathsOrLeavingProbeFiles() throws Exception {
        var result = indicator(Long.MAX_VALUE).health();
        assertThat(result.getStatus()).isEqualTo(Status.DOWN);
        assertThat(result.getDetails()).containsOnlyKeys("reason");
        assertThat(result.getDetails().get("reason")).isEqualTo("ARTIFACT_STORAGE_UNAVAILABLE");
        try (var paths = Files.walk(root)) {
            assertThat(paths.filter(Files::isRegularFile).toList()).isEmpty();
        }
    }

    @Test void blockedDirectoryFailsAndCanRecover() throws Exception {
        var blocked = root.resolve("artifacts");
        Files.writeString(blocked, "not a directory");
        var health = indicator(0);
        assertThat(health.health().getStatus()).isEqualTo(Status.DOWN);
        assertThat(Files.readString(blocked)).isEqualTo("not a directory");
        Files.delete(blocked);
        assertThat(health.health().getStatus()).isEqualTo(Status.UP);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"readings","inventory"})
    void symlinkedPublicationDirectoryIsRejectedWithoutWritingOutsideRoot(String child) throws Exception {
        Files.createDirectories(root.resolve("artifacts"));
        var outside = Files.createDirectory(root.resolve("outside"));
        Files.createSymbolicLink(root.resolve("artifacts/"+child), outside);
        assertThat(indicator(0).health().getStatus()).isEqualTo(Status.DOWN);
        try (var entries = Files.list(outside)) { assertThat(entries.toList()).isEmpty(); }
    }
}
