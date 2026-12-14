package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.stats.dto.RunListItemDto;
import com.estebanmm13.pytra_api.stats.dto.RunListPageDto;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * The all-time runs list, a page at a time: the client asks the first page and then more on demand, so
 * a long history never travels whole. Out-of-range values are clamped like the other stats limits.
 */
@Service
@RequiredArgsConstructor
public class RunListService {

    /** Largest page served. */
    static final int MAX_PAGE_SIZE = 50;

    private final ExperienceRepository experienceRepository;

    @Transactional(readOnly = true)
    public RunListPageDto getRuns(Long userId, int page, int size, boolean oldestFirst) {
        int safeSize = Math.clamp(size, 1, MAX_PAGE_SIZE);
        int safePage = Math.max(0, page);
        PageRequest request = PageRequest.of(safePage, safeSize);
        List<RunListItemDto> items = oldestFirst
                ? experienceRepository.findRunListPageOldestFirst(userId, request)
                : experienceRepository.findRunListPageNewestFirst(userId, request);
        return new RunListPageDto(items, experienceRepository.countByUserId(userId), safePage, safeSize);
    }
}
