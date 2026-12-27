package com.estebanmm13.pytra_api.games.service.genreService;

import com.estebanmm13.pytra_api.games.dto.genre.GenreRequestDto;
import com.estebanmm13.pytra_api.games.dto.genre.GenreResponseDto;
import com.estebanmm13.pytra_api.games.mapper.GenreMapper;
import com.estebanmm13.pytra_api.games.model.Genre;
import com.estebanmm13.pytra_api.games.repository.GenreRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class GenreServiceImpl implements GenreService {

    private final GenreRepository genreRepository;
    private final GenreMapper genreMapper;
    private final GenreCreationGuard creationGuard;

    @Override
    public List<GenreResponseDto> findAllGenres() {
        List<Genre> genres = genreRepository.findAll();
        List<GenreResponseDto> genreResponseDtos = new ArrayList<>();
        for (Genre genre : genres) {
            genreResponseDtos.add(genreMapper.toResponseDto(genre));
        }
        return genreResponseDtos;
    }

    @Override
    public GenreCreationResult createIfMissing(Long userId, GenreRequestDto genreRequestDto) {
        String name = genreRequestDto.getName().toUpperCase(Locale.ROOT);
        Optional<Genre> existing = genreRepository.findByNameIgnoreCase(name);
        if (existing.isPresent()) {
            return new GenreCreationResult(genreMapper.toResponseDto(existing.get()), false);
        }
        // Capacity first, so a full catalog does not also burn the user's rate-limit slots.
        creationGuard.checkCapacity(genreRepository.count());
        creationGuard.acquire(userId);
        Genre genre = Genre.builder().name(name).build();
        try {
            genreRepository.saveAndFlush(genre);
        } catch (DataIntegrityViolationException e) {
            // Another request created the same name in between (unique name): return that one.
            return genreRepository.findByNameIgnoreCase(name)
                    .map(g -> new GenreCreationResult(genreMapper.toResponseDto(g), false))
                    .orElseThrow(() -> e);
        }
        return new GenreCreationResult(genreMapper.toResponseDto(genre), true);
    }
}
