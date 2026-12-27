package com.estebanmm13.pytra_api.auth.dto.resetPassword;

import com.estebanmm13.pytra_api.auth.validation.ValidPassword;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ResetPasswordRequestDto {

    @NotBlank
    private String token;

    @NotBlank
    @ValidPassword
    private String newPassword;
}
