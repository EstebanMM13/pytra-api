package com.estebanmm13.pytra_api.platforms.service;

import com.estebanmm13.pytra_api.catalog.CatalogCreationGuard;
import com.estebanmm13.pytra_api.error.ResourceLimitExceededException;
import com.estebanmm13.pytra_api.error.TooManyRequestsException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/** {@link CatalogCreationGuard} of the platform catalog: 429 PLATFORM_RATE_LIMITED, 409 PLATFORM_CATALOG_FULL. */
@Component
public class PlatformCreationGuard extends CatalogCreationGuard {

    @Autowired
    public PlatformCreationGuard(@Value("${app.platforms.create-rate-limit.max-per-window:20}") int maxCreatesPerWindow,
                                 @Value("${app.platforms.create-rate-limit.window:1h}") Duration window,
                                 @Value("${app.platforms.max-total:200}") long maxTotal) {
        this(maxCreatesPerWindow, window, maxTotal, Clock.systemUTC());
    }

    PlatformCreationGuard(int maxCreatesPerWindow, Duration window, long maxTotal, Clock clock) {
        super(maxCreatesPerWindow, window, maxTotal, clock,
                TooManyRequestsException.PLATFORM_RATE_LIMITED, ResourceLimitExceededException.PLATFORM_CATALOG_FULL);
    }
}
