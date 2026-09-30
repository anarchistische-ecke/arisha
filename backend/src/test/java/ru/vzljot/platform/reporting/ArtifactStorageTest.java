package ru.vzljot.platform.reporting;

import static org.assertj.core.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.reporting.ExportModels.Artifact;

class ArtifactStorageTest {
    @TempDir Path directory;
    final Clock clock = Clock.fixed(Instant.parse("2026-09-21T00:00:00Z"), ZoneOffset.UTC);

    ArtifactStorage storage() { return new ArtifactStorage(new ExportProperties(directory.toString(), 365), clock); }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"CSV", "XLSX"})
    void publishesAndVerifiesTheExactBytesAndRejectsCorruption(String format) throws Exception {
        var storage = storage();
        var temporary = storage.temporary(UUID.randomUUID(), UUID.randomUUID());
        Files.writeString(temporary, "\ufeffa,b\r\n0,NULL_VALUE\r\n");
        var artifact = storage.publish(UUID.randomUUID(), temporary, format);
        assertThat(temporary).doesNotExist();
        try (var input = storage.verifiedStream(artifact)) {
            assertThat(input.readAllBytes()).isEqualTo(Files.readAllBytes(directory.resolve(artifact.relativePath())));
        }
        Files.writeString(directory.resolve(artifact.relativePath()), "corrupt");
        assertThatThrownBy(() -> storage.verifiedStream(artifact)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.code()).isEqualTo("ARTIFACT_UNAVAILABLE"));
    }

    @Test
    void rejectsExpiredFilesTraversalAndSymlinks() throws Exception {
        var storage = storage();
        var id = UUID.randomUUID();
        var expired = new Artifact(id, id, "readings/" + id + ".csv", "file.csv", 0, "0".repeat(64), "text/csv", clock.instant(), clock.instant(), null);
        assertThatThrownBy(() -> storage.verifiedStream(expired)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.code()).isEqualTo("ARTIFACT_EXPIRED"));
        var traversal = new Artifact(id, id, "../secret.csv", "file.csv", 0, "0".repeat(64), "text/csv", clock.instant(), clock.instant().plusSeconds(3600), null);
        assertThatThrownBy(() -> storage.verifiedStream(traversal)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.code()).isEqualTo("ARTIFACT_UNAVAILABLE"));
        Files.createDirectory(directory.resolve("readings"));
        var secret = Files.writeString(directory.resolve("secret.csv"), "secret");
        Files.createSymbolicLink(directory.resolve("readings/" + id + ".csv"), secret);
        var symlink = new Artifact(id, id, "readings/" + id + ".csv", "file.csv", 6, "0".repeat(64), "text/csv", clock.instant(), clock.instant().plusSeconds(3600), null);
        assertThatThrownBy(() -> storage.verifiedStream(symlink)).isInstanceOf(ApiException.class);
    }
}
