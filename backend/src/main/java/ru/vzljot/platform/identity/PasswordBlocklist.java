package ru.vzljot.platform.identity;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/** Compact sorted SHA-256 index. These are public corpus hashes, never user hashes. */
final class PasswordBlocklist {
    private static final int HASH_BYTES = 32;
    private static final int MAX_ENTRIES = 2_000_000;
    private final byte[] hashes;

    private PasswordBlocklist(byte[] hashes) { this.hashes = hashes; }

    static PasswordBlocklist read(InputStream source, int count, String checksum) throws IOException {
        if (source == null || count < 1 || count > MAX_ENTRIES || checksum == null || !checksum.matches("[a-f0-9]{64}")) {
            throw new IllegalStateException("Invalid offline password blocklist metadata");
        }
        var hashes = source.readNBytes(count * HASH_BYTES + 1);
        if (hashes.length != count * HASH_BYTES || !HexFormat.of().formatHex(digest(hashes)).equals(checksum)) {
            throw new IllegalStateException("Offline password blocklist integrity check failed");
        }
        for (int index = HASH_BYTES; index < hashes.length; index += HASH_BYTES) {
            if (Arrays.compareUnsigned(hashes, index - HASH_BYTES, index, hashes, index, index + HASH_BYTES) >= 0) {
                throw new IllegalStateException("Offline password blocklist must be sorted and unique");
            }
        }
        return new PasswordBlocklist(hashes);
    }

    boolean contains(String password) {
        var hash = digest(password.getBytes(StandardCharsets.UTF_8));
        int low = 0, high = hashes.length / HASH_BYTES - 1;
        while (low <= high) {
            int middle = low + (high - low) / 2, offset = middle * HASH_BYTES;
            int comparison = Arrays.compareUnsigned(hash, 0, HASH_BYTES, hashes, offset, offset + HASH_BYTES);
            if (comparison == 0) return true;
            if (comparison < 0) high = middle - 1;
            else low = middle + 1;
        }
        return false;
    }

    private static byte[] digest(byte[] bytes) {
        try { return MessageDigest.getInstance("SHA-256").digest(bytes); }
        catch (NoSuchAlgorithmException error) { throw new IllegalStateException("SHA-256 is unavailable"); }
    }
}
