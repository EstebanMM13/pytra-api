package com.estebanmm13.pytra_api.games.service.genreService;

import com.estebanmm13.pytra_api.catalog.CatalogCreationGuard;
import com.estebanmm13.pytra_api.error.ResourceLimitExceededException;
import com.estebanmm13.pytra_api.error.TooManyRequestsException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/** {@link CatalogCreationGuard} of the genre catalog: 429 GENRE_RATE_LIMITED, 409 GENRE_CATALOG_FULL. */
@Component
public class GenreCreationGuard extends CatalogCreationGuard {

    @Autowired
    public GenreCreationGuard(@Value("${app.genres.create-rate-limit.max-per-window:20}") int maxCreatesPerWindow,
                              @Value("${app.genres.create-rate-limit.window:1h}") Duration window,
                              @Value("${app.genres.max-total:200}") long maxTotal) {
        this(maxCreatesPerWindow, window, maxTotal, Clock.systemUTC());
    }

    GenreCreationGuard(int maxCreatesPerWindow, Duration window, long maxTotal, Clock clock) {
        super(maxCreatesPerWindow, window, maxTotal, clock,
                TooManyRequestsException.GENRE_RATE_LIMITED, ResourceLimitExceededException.GENRE_CATALOG_FULL);
    }
}
