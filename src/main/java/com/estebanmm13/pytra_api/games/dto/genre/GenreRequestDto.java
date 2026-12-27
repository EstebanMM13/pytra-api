package com.estebanmm13.pytra_api.games.dto.genre;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class GenreRequestDto {

    /** Trimmed on binding, so the 1..50 limit applies to the trimmed name. */
    @NotBlank
    @Size(max = 50)
    private String name;

    public void setName(String name) {
        this.name = name != null ? name.trim().replaceAll("\\s+", " ") : null;
    }
}
