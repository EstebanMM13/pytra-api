package com.estebanmm13.pytra_api.auth.dto.exchangeToken;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ExchangeCodeTokenRequestDto {

    @NotBlank
    private String code;

    /** PKCE verifier; required when the login was started with a {@code code_challenge}, refused otherwise. */
    private String codeVerifier;

}
