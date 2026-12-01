package ru.vzljot.platform.reporting;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.reporting.ExportModels.Artifact;

@Component
public class ArtifactStorage {
    private final ExportProperties properties;
    private final Clock clock;

    ArtifactStorage(ExportProperties properties, Clock clock) { this.properties = properties; this.clock = clock; }

    /** Exercise the same write/atomic-publish path used by exports, without exposing a file. */
    void checkWritable(long minimumFreeBytes) throws IOException {
        checkWritable("readings",minimumFreeBytes);
        checkWritable("inventory",minimumFreeBytes);
        checkWritable("tgk01", minimumFreeBytes);
    }

    private void checkWritable(String child,long minimumFreeBytes) throws IOException {
        var temporaryDirectory = directory("tmp");
        var publishedDirectory = directory(child);
        if (Files.getFileStore(temporaryDirectory).getUsableSpace() < minimumFreeBytes
                || Files.getFileStore(publishedDirectory).getUsableSpace() < minimumFreeBytes) {
            throw new IOException("Insufficient artifact storage space");
        }
        var name = ".health-" + UUID.randomUUID() + ".tmp";
        var temporary = temporaryDirectory.resolve(name);
        var published = publishedDirectory.resolve(name);
        var payload = UUID.randomUUID().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try {
            try (var channel = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                var buffer = java.nio.ByteBuffer.wrap(payload);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            Files.move(temporary, published, StandardCopyOption.ATOMIC_MOVE);
            if (!java.util.Arrays.equals(payload, Files.readAllBytes(published))) {
                throw new IOException("Artifact storage verification failed");
            }
        } finally {
            try { Files.deleteIfExists(temporary); }
            finally { Files.deleteIfExists(published); }
        }
    }

    public Path temporary(UUID job, UUID token) throws IOException {
        return Files.createFile(directory("tmp").resolve(job + "-" + token + ".tmp"));
    }

    Artifact publish(UUID job, Path temporary) throws IOException { return publish(job, temporary, "CSV"); }

    Artifact publish(UUID job, Path temporary, String format) throws IOException {
        return publish(job,temporary,format,"readings");
    }

    public Artifact publishInventory(UUID job,Path temporary) throws IOException {
        return publish(job,temporary,"XLSX","inventory");
    }

    Artifact publishTgk01(UUID job, Path temporary) throws IOException {
        return publish(job, temporary, "ZIP", "tgk01");
    }

    private Artifact publish(UUID job,Path temporary,String format,String child) throws IOException {
        var mediaType = switch (format) {
            case "CSV" -> "text/csv;charset=UTF-8";
            case "XLSX" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "ZIP" -> {
                if (!child.equals("tgk01")) throw new IOException("Unsupported artifact format");
                yield "application/zip";
            }
            default -> throw new IOException("Unsupported artifact format");
        };
        var extension = format.toLowerCase(java.util.Locale.ROOT);
        var id = UUID.randomUUID();
        var digest = digest();
        try (var input = Files.newInputStream(temporary, LinkOption.NOFOLLOW_LINKS)) { hash(input, digest); }
        long size = Files.size(temporary);
        var finalPath = directory(child).resolve(id + "." + extension);
        // Fail if atomic rename is unsupported: never publish a partially copied file.
        Files.move(temporary, finalPath, StandardCopyOption.ATOMIC_MOVE);
        var now = clock.instant();
        return new Artifact(id, job, child+"/" + id + "." + extension, child+"-" + job + "." + extension, size,
                HexFormat.of().formatHex(digest.digest()), mediaType, now,
                now.plus(Duration.ofDays(properties.retentionDays())), null);
    }

    void ensureRetained(Artifact artifact) {
        if (artifact.expiredAt() != null || !artifact.retainUntil().isAfter(clock.instant())) {
            throw new ApiException(HttpStatus.GONE, "ARTIFACT_EXPIRED", "Срок хранения файла истёк.");
        }
    }

    public InputStream verifiedStream(Artifact artifact) {
        ensureRetained(artifact);
        FileChannel channel = null;
        try {
            var path = path(artifact.relativePath());
            channel = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
            var input = Channels.newInputStream(channel);
            var digest = digest();
            hash(input, digest);
            if (channel.size() != artifact.sizeBytes() || !HexFormat.of().formatHex(digest.digest()).equals(artifact.sha256())) {
                throw new IOException("Artifact integrity mismatch");
            }
            channel.position(0);
            return input;
        } catch (IOException invalid) {
            if (channel != null) try { channel.close(); } catch (IOException ignored) {}
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ARTIFACT_UNAVAILABLE",
                    "Файл недоступен или не прошёл проверку целостности. Обратитесь к администратору.");
        }
    }

    public void delete(Artifact artifact) throws IOException { Files.deleteIfExists(path(artifact.relativePath())); }

    void cleanup(ExportRepository repository) throws IOException {
        cleanup("readings",repository::fileReferenced);
    }

    public void cleanupInventory(java.util.function.Predicate<String> referenced) throws IOException {
        cleanup("inventory",referenced);
    }

    void cleanupTgk01(java.util.function.Predicate<String> referenced) throws IOException {
        cleanup("tgk01", referenced);
    }

    private void cleanup(String child,java.util.function.Predicate<String> referenced) throws IOException {
        var cutoff = clock.instant().minus(Duration.ofHours(24));
        try (var entries = Files.list(directory("tmp"))) {
            for (var path : entries.toList()) {
                if (path.getFileName().toString().matches("[0-9a-f-]{36}-[0-9a-f-]{36}\\.tmp")
                        && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                        && Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff)) Files.delete(path);
            }
        }
        try (var entries = Files.list(directory(child))) {
            for (var path : entries.toList()) {
                var name = path.getFileName().toString();
                if (name.matches("[0-9a-f-]{36}\\.(csv|xlsx|zip)") && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                        && Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff)
                        && !referenced.test(child+"/" + name)) Files.delete(path);
            }
        }
    }

    private Path path(String relative) throws IOException {
        if (!relative.matches("((readings|inventory)/[0-9a-f-]{36}\\.(csv|xlsx)|tgk01/[0-9a-f-]{36}\\.zip)")) throw new IOException("Invalid artifact path");
        var pieces=relative.split("/",2);
        return directory(pieces[0]).resolve(pieces[1]);
    }

    private Path directory(String child) throws IOException {
        var root = Path.of(properties.directory()).toAbsolutePath().normalize();
        Files.createDirectories(root);
        var directory = root.toRealPath().resolve(child);
        Files.createDirectories(directory);
        if (Files.isSymbolicLink(directory)) throw new IOException("Artifact directory must not be a symbolic link");
        return directory;
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static void hash(InputStream input, MessageDigest digest) throws IOException {
        var buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
    }
}
