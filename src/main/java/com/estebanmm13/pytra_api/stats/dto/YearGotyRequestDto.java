package com.estebanmm13.pytra_api.stats.dto;

import lombok.Getter;
import lombok.Setter;

/** The GOTY picked among the games tied on the year's best average; null goes back to the automatic pick. */
@Getter
@Setter
public class YearGotyRequestDto {
    private Long gameId;
}
