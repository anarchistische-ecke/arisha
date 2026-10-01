package ru.vzljot.platform.identity;

import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import ru.vzljot.platform.common.ApiException;

@Service
class PasswordPolicy {
    private final PasswordBlocklist blocklist;

    PasswordPolicy(ObjectMapper json) {
        try (var metadata = PasswordPolicy.class.getResourceAsStream("/security/passwords/manifest.json");
             var hashes = PasswordPolicy.class.getResourceAsStream("/security/passwords/blocked-sha256.bin")) {
            if (metadata == null) throw new IllegalStateException("Offline password blocklist manifest is missing");
            var manifest = json.readTree(metadata);
            if (!"sha256-utf8-sorted-v1".equals(manifest.path("format").asText())) {
                throw new IllegalStateException("Unsupported offline password blocklist format");
            }
            blocklist = PasswordBlocklist.read(hashes, manifest.path("entryCount").asInt(), manifest.path("sha256").asText());
        } catch (IOException error) {
            throw new IllegalStateException("Cannot read the offline password blocklist");
        }
    }

    void validate(String password) {
        if (password != null && password.isBlank()) {
            throw rejected("PASSWORD_BLANK", "Пароль не должен состоять только из пробельных символов.");
        }
        if (password == null || password.codePointCount(0, password.length()) < 12) {
            throw rejected("PASSWORD_TOO_SHORT", "Пароль должен содержать не менее 12 символов.");
        }
        if (password.codePointCount(0, password.length()) > 1024) {
            throw rejected("PASSWORD_TOO_LONG", "Пароль не должен превышать 1024 символа.");
        }
        if (password.codePoints().anyMatch(code -> code >= 0xD800 && code <= 0xDFFF)) {
            throw rejected("PASSWORD_INVALID_ENCODING", "Пароль содержит некорректные символы Unicode.");
        }
        if (blocklist.contains(password)) {
            throw rejected("PASSWORD_COMPROMISED", "Этот пароль встречается в списке распространённых или скомпрометированных паролей. Выберите другой пароль или длинную парольную фразу.");
        }
    }

    private ApiException rejected(String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
    }
}
