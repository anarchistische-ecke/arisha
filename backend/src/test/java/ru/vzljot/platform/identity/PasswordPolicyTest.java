package ru.vzljot.platform.identity;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.password.PasswordEncoder;
import ru.vzljot.platform.common.ApiException;
import tools.jackson.databind.json.JsonMapper;

class PasswordPolicyTest {
    private static final PasswordPolicy POLICY = new PasswordPolicy(JsonMapper.builder().build());

    @Test void packagedCorpusRejectsACommonPasswordLongEnoughForTheLengthRule() {
        assertThatThrownBy(() -> POLICY.validate("123456789012"))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.code()).isEqualTo("PASSWORD_COMPROMISED");
                    assertThat(error.getMessage()).doesNotContain("123456789012");
                });
    }

    @Test void supportsUnicodeCodePointsAndExactWhitespaceWithoutNormalization() {
        assertThatCode(() -> POLICY.validate("🙂".repeat(12))).doesNotThrowAnyException();
        assertThatCode(() -> POLICY.validate("Ж🙂".repeat(512))).doesNotThrowAnyException();
        assertThatCode(() -> POLICY.validate(" 123456789012 ")).doesNotThrowAnyException();
        assertThatCode(() -> POLICY.validate("Северный лес 🍃 открытая тропа 2026")).doesNotThrowAnyException();
        assertThatThrownBy(() -> POLICY.validate("🙂".repeat(6))).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.code()).isEqualTo("PASSWORD_TOO_SHORT"));
    }

    @Test void refusesNullOverlongBlankAndMalformedUnicodeWithoutEchoingValues() {
        for (var password : Arrays.asList(null, "abcdefghijk", "Z".repeat(1025), " ".repeat(12), "x".repeat(12) + '\uD800')) {
            assertThatThrownBy(() -> POLICY.validate(password)).isInstanceOf(ApiException.class);
        }
    }

    @Test void binarySearchFindsFirstMiddleAndLastAndDoesNotReturnFalsePositives() throws Exception {
        var values = List.of("public-fixture-a", "public-fixture-b", "public-fixture-c");
        var hashes = values.stream().map(value -> digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .sorted(Arrays::compareUnsigned).toList();
        var data = new byte[96]; for (int i = 0; i < 3; i++) System.arraycopy(hashes.get(i), 0, data, i * 32, 32);
        var list = PasswordBlocklist.read(new ByteArrayInputStream(data), 3, checksum(data));
        for (var value : values) assertThat(list.contains(value)).isTrue();
        assertThat(list.contains("public-fixture-not-present")).isFalse();
    }

    @Test void checksumTruncationAndTrailingBytesCannotSilentlyDisableScreening() {
        var data = digest("public-fixture-a".getBytes());
        assertThatThrownBy(() -> PasswordBlocklist.read(new ByteArrayInputStream(data), 1, "0".repeat(64))).isInstanceOf(IllegalStateException.class);
        for (var broken : List.of(Arrays.copyOf(data, 31), Arrays.copyOf(data, 33))) {
            assertThatThrownBy(() -> PasswordBlocklist.read(new ByteArrayInputStream(broken), 1, checksum(data))).isInstanceOf(IllegalStateException.class);
        }
        assertThatThrownBy(() -> PasswordBlocklist.read(null, 0, checksum(data))).isInstanceOf(IllegalStateException.class);
    }

    @Test void matchingChecksumDoesNotPermitUnsortedOrDuplicateEntries() {
        var unsorted = new byte[64]; unsorted[0] = 1;
        var duplicate = new byte[64];
        for (var data : List.of(unsorted, duplicate)) {
            assertThatThrownBy(() -> PasswordBlocklist.read(new ByteArrayInputStream(data), 2, checksum(data)))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("sorted and unique");
        }
    }

    @Test void bootstrapRejectsKnownCommonPasswordsBeforeEncodingOrCreatingAnAccount() {
        var repository = mock(IdentityRepository.class); var encoder = mock(PasswordEncoder.class);
        var runner = new BootstrapAdminRunner(new BootstrapAdminProperties(true, "fixture", "Fixture", "123456789012"),
                repository, encoder, Clock.systemUTC(), POLICY);
        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments())).isInstanceOf(ApiException.class);
        verify(repository).userExists(); verifyNoMoreInteractions(repository); verifyNoInteractions(encoder);
    }

    @Test void existingInstallationsDoNotRevalidateOrReplaceTheirBootstrapCredential() {
        var repository = mock(IdentityRepository.class); var encoder = mock(PasswordEncoder.class);
        when(repository.userExists()).thenReturn(true);
        var runner = new BootstrapAdminRunner(new BootstrapAdminProperties(true, "fixture", "Fixture", "123456789012"),
                repository, encoder, Clock.systemUTC(), POLICY);
        assertThatCode(() -> runner.run(new DefaultApplicationArguments())).doesNotThrowAnyException();
        verifyNoInteractions(encoder);
    }

    @Test void passwordBearingRequestsAndBootstrapConfigurationHaveRedactedDiagnostics() {
        var secret = "private-fixture-value";
        for (var value : List.of(new BootstrapAdminProperties(true, "fixture", "Fixture", secret),
                new SessionController.LoginRequest("fixture", secret), new SessionController.ChangePasswordRequest(secret, secret),
                new SessionController.ReauthenticationRequest(secret, "users.manage"))) {
            assertThat(value.toString()).doesNotContain(secret);
        }
    }

    private static byte[] digest(byte[] data) {
        try { return MessageDigest.getInstance("SHA-256").digest(data); }
        catch (Exception error) { throw new AssertionError(error); }
    }
    private static String checksum(byte[] data) { return HexFormat.of().formatHex(digest(data)); }
}
