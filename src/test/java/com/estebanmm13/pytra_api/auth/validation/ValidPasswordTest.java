package com.estebanmm13.pytra_api.auth.validation;

import com.estebanmm13.pytra_api.auth.dto.register.RegisterRequestDto;
import com.estebanmm13.pytra_api.auth.dto.resetPassword.ResetPasswordRequestDto;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** A password the DTOs accept is always one BCrypt can encode (at most 72 bytes). */
class ValidPasswordTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    static Stream<Arguments> passwords() {
        return Stream.of(
                Arguments.of("1234567", false),
                Arguments.of("12345678", true),
                Arguments.of("a".repeat(72), true),
                Arguments.of("a".repeat(73), false),
                Arguments.of("ñ".repeat(36), true),
                Arguments.of("ñ".repeat(37), false));
    }

    @ParameterizedTest
    @MethodSource("passwords")
    void registerAndResetShareTheRule(String password, boolean valid) {
        RegisterRequestDto register = new RegisterRequestDto();
        register.setUsername("alice");
        register.setEmail("alice@example.test");
        register.setPassword(password);
        ResetPasswordRequestDto reset = new ResetPasswordRequestDto();
        reset.setToken("token");
        reset.setNewPassword(password);

        assertThat(validator.validate(register).isEmpty()).isEqualTo(valid);
        assertThat(validator.validate(reset).isEmpty()).isEqualTo(valid);
        if (valid) {
            assertThat(new BCryptPasswordEncoder(4).encode(password)).isNotBlank();
        }
    }
}
