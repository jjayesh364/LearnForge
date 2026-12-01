package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

class Argon2PasswordServiceTests {

    private final PasswordEncoder encoder = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();

    @Test
    void encodesUsingArgon2idWithUniqueSaltsAndVerifiesCorrectly() {
        String raw = "CorrectHorseBatteryStaple2026!";
        String hash1 = encoder.encode(raw);
        String hash2 = encoder.encode(raw);

        assertThat(hash1).startsWith("$argon2id$");
        assertThat(hash2).startsWith("$argon2id$");
        assertThat(hash1).isNotEqualTo(hash2);
        assertThat(encoder.matches(raw, hash1)).isTrue();
        assertThat(encoder.matches("WrongPassword123!", hash1)).isFalse();
    }
}
