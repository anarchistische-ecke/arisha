package ru.vzljot.platform.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class Sha256Test {
    @Test
    void producesStableLowercaseHex() {
        assertThat(Sha256.hex("session-token"))
                .isEqualTo("c101e911469c969171040b50d70543313cf968fdef5bacc780776f8fb399ab36");
    }

    @Test
    void doesNotExposeTheInput() {
        assertThat(Sha256.hex("secret")).doesNotContain("secret").hasSize(64);
    }
}
