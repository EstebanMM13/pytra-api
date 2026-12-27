package com.estebanmm13.pytra_api.auth.validation;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Size;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;

/**
 * Rules for a new password: at least 8 characters and at most 72 bytes in UTF-8, the most BCrypt takes (its
 * encoder throws beyond that). Bytes, not characters: "ñ" counts two and an emoji four. Not for login, where a
 * longer password is just a wrong one. A null value passes, so add {@code @NotBlank}.
 */
@Documented
@Constraint(validatedBy = ValidPassword.ByteLength.class)
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Size(min = 8)
public @interface ValidPassword {

    int MAX_BYTES = 72;

    String message() default "must be at most " + MAX_BYTES + " bytes";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class ByteLength implements ConstraintValidator<ValidPassword, String> {
        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            return value == null || value.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
        }
    }
}
