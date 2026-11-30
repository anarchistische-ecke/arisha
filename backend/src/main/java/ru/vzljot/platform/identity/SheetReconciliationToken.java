package ru.vzljot.platform.identity;

import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.regex.Pattern;
import ru.vzljot.platform.common.Sha256;

final class SheetReconciliationToken {
    private static final Pattern DIGEST = Pattern.compile("[a-f0-9]{64}");
    private static final Pattern AUTHORIZATION = Pattern.compile("Bearer ([A-Za-z0-9_-]{43})", Pattern.CASE_INSENSITIVE);
    private final byte[] expected;

    SheetReconciliationToken(String configuredDigest) {
        if (configuredDigest.isEmpty()) {
            expected = null;
        } else {
            if (!DIGEST.matcher(configuredDigest).matches()) {
                throw new IllegalArgumentException("Invalid Sheet reconciliation token digest");
            }
            expected = HexFormat.of().parseHex(configuredDigest);
        }
    }

    boolean matches(Enumeration<String> headers) {
        if (expected == null || headers == null || !headers.hasMoreElements()) return false;
        var header = headers.nextElement();
        if (headers.hasMoreElements() || header == null || header.length() != 50) return false;
        var match = AUTHORIZATION.matcher(header);
        return match.matches() && MessageDigest.isEqual(expected, HexFormat.of().parseHex(Sha256.hex(match.group(1))));
    }
}
