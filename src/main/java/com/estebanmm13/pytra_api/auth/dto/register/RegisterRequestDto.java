package com.estebanmm13.pytra_api.auth.dto.register;

import com.estebanmm13.pytra_api.auth.validation.ValidUsername;
import com.estebanmm13.pytra_api.auth.validation.ValidPassword;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class RegisterRequestDto {

    @NotBlank
    @ValidUsername
    private String username;

    @NotBlank
    @Email
    private String email;

    @NotBlank
    @ValidPassword
    private String password;

    public void setUsername(String username) {
        this.username = username == null ? null : username.trim();
    }
}