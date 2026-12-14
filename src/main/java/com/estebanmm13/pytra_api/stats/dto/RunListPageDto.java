package com.estebanmm13.pytra_api.stats.dto;

import java.util.List;

/**
 * A page of the all-time runs list ({@code GET /stats/runs}).
 *
 * @param items the page's runs, in the asked order
 * @param total every run of the user, for "show all (N)" and to know when the last page was read
 * @param page  the page served (0-based, after clamping)
 * @param size  the page size served (after clamping to 1-50)
 */
public record RunListPageDto(List<RunListItemDto> items, long total, int page, int size) {
}
