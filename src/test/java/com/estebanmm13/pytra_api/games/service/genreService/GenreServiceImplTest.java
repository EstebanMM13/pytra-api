package com.estebanmm13.pytra_api.games.service.genreService;

import com.estebanmm13.pytra_api.error.ResourceLimitExceededException;
import com.estebanmm13.pytra_api.error.TooManyRequestsException;
import com.estebanmm13.pytra_api.games.dto.genre.GenreRequestDto;
import com.estebanmm13.pytra_api.games.mapper.GenreMapper;
import com.estebanmm13.pytra_api.games.model.Genre;
import com.estebanmm13.pytra_api.games.repository.GenreRepository;
import jakarta.validation.Validation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Creating genres is limited like creating platforms: the catalog is shared by every user. */
class GenreServiceImplTest {

    private final GenreRepository repository = mock(GenreRepository.class);
    private final GenreCreationGuard guard = new GenreCreationGuard(2, Duration.ofHours(1), 200, Clock.systemUTC());
    private final GenreServiceImpl service = new GenreServiceImpl(repository, new GenreMapper(), guard);

    @BeforeEach
    void setUp() {
        when(repository.findByNameIgnoreCase(anyString())).thenReturn(Optional.empty());
    }

    @Test
    void createsUpToTheUsersLimitThen429WhileExistingNamesStayFree() {
        assertThat(service.createIfMissing(1L, request("roguelike")).getCreated()).isTrue();
        service.createIfMissing(1L, request("metroidvania"));

        assertThatThrownBy(() -> service.createIfMissing(1L, request("puzzle")))
                .isInstanceOf(TooManyRequestsException.class)
                .hasMessage(TooManyRequestsException.GENRE_RATE_LIMITED);
        assertThat(service.createIfMissing(2L, request("puzzle")).getCreated()).as("per user").isTrue();

        when(repository.findByNameIgnoreCase("RPG")).thenReturn(Optional.of(genre("RPG")));
        assertThat(service.createIfMissing(1L, request(" rpg ")).getCreated()).isFalse();
    }

    @Test
    void aFullCatalogTakesNoMoreGenres() {
        when(repository.count()).thenReturn(200L);

        assertThatThrownBy(() -> service.createIfMissing(1L, request("puzzle")))
                .isInstanceOf(ResourceLimitExceededException.class)
                .hasMessage(ResourceLimitExceededException.GENRE_CATALOG_FULL);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void losingARaceReturnsTheGenreTheOtherRequestCreated() {
        when(repository.findByNameIgnoreCase("PUZZLE"))
                .thenReturn(Optional.empty(), Optional.of(genre("PUZZLE")));
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup"));

        GenreCreationResult result = service.createIfMissing(1L, request("puzzle"));

        assertThat(result.getCreated()).isFalse();
        assertThat(result.getGenreResponseDto().getName()).isEqualTo("PUZZLE");
    }

    @Test
    void namesAreTrimmedAndLimitedTo50Characters() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertThat(validator.validate(request("  " + "a".repeat(50) + "  "))).isEmpty();
            assertThat(validator.validate(request("a".repeat(51)))).hasSize(1);
            assertThat(validator.validate(request("   "))).hasSize(1);
        }
    }

    private static Genre genre(String name) {
        return Genre.builder().id(7L).name(name).build();
    }

    private static GenreRequestDto request(String name) {
        GenreRequestDto dto = new GenreRequestDto();
        dto.setName(name);
        return dto;
    }
}
