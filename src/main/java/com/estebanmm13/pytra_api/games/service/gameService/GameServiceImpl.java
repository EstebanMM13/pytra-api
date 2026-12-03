package com.estebanmm13.pytra_api.games.service.gameService;

import com.estebanmm13.pytra_api.error.DuplicateResourceException;
import com.estebanmm13.pytra_api.error.InvalidRequestException;
import com.estebanmm13.pytra_api.error.ResourceNotFoundException;
import com.estebanmm13.pytra_api.experiences.service.gameStats.GameExperienceStats;
import com.estebanmm13.pytra_api.experiences.service.gameStats.GameExperienceStatsCalculator;
import com.estebanmm13.pytra_api.games.dto.game.GameRequestDto;
import com.estebanmm13.pytra_api.games.dto.game.GameResponseDto;
import com.estebanmm13.pytra_api.games.mapper.GameMapper;
import com.estebanmm13.pytra_api.games.model.Game;
import com.estebanmm13.pytra_api.games.model.Genre;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.games.model.Saga;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import com.estebanmm13.pytra_api.games.repository.GenreRepository;
import com.estebanmm13.pytra_api.games.repository.SagaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class GameServiceImpl implements GameService {

    /** 400 code of a base game (DLC link) the rules refuse; fieldErrors.parentGameId tells which rule. */
    public static final String INVALID_PARENT_GAME = "INVALID_PARENT_GAME";
    /** The base game is a pending import, not a library game. */
    public static final String PARENT_NOT_CONFIRMED = "PARENT_NOT_CONFIRMED";
    /** A game cannot be its own base game. */
    public static final String PARENT_IS_SELF = "PARENT_IS_SELF";
    /** The base game is a DLC itself: DLCs are one level deep. */
    public static final String PARENT_IS_DLC = "PARENT_IS_DLC";
    /** The game has DLCs, so it cannot become a DLC. */
    public static final String GAME_HAS_DLCS = "GAME_HAS_DLCS";
    /** Only library (CONFIRMED) games can be DLCs. */
    public static final String DLC_NOT_CONFIRMED = "DLC_NOT_CONFIRMED";
    private static final String PARENT_GAME_FIELD = "parentGameId";

    private final GameRepository gameRepository;
    private final SagaRepository sagaRepository;
    private final GenreRepository genreRepository;
    private final GameMapper gameMapper;
    private final GameExperienceStatsCalculator gameExperienceStatsCalculator;

    @Override
    @Transactional(readOnly = true)
    public List<GameResponseDto> findAllByUser(Long userId) {
        // Saga and genres fetched in the same query, aggregates in one more: no per-game queries.
        List<Game> games = gameRepository.findAllByUserIdWithSagaAndGenres(userId);
        Map<Long, GameExperienceStats> statsByGame = gameExperienceStatsCalculator.byGame(userId);
        List<GameResponseDto> gameResponseDtos = new ArrayList<>();
        for (Game game : games) {
            gameResponseDtos.add(gameMapper.toResponseDto(
                    game, statsByGame.getOrDefault(game.getId(), GameExperienceStats.EMPTY)));
        }
        return gameResponseDtos;
    }

    @Override
    public GameResponseDto findById(Long id, Long userId) {
        // Saga and genres in the same query instead of two lazy loads while mapping.
        Optional<Game> game = gameRepository.findWithSagaAndGenresByIdAndUserId(id, userId);
        if (game.isPresent()) {
            return gameMapper.toResponseDto(game.get(), gameExperienceStatsCalculator.forGame(id, userId));
        } else {
            throw new ResourceNotFoundException("Game not found");
        }
    }

    @Override
    @Transactional
    public GameResponseDto create(GameRequestDto gameRequestDto, Long userId) {
        if (gameRepository.existsByUserIdAndNameIgnoreCase(userId, gameRequestDto.getName())) {
            throw new DuplicateResourceException("Game already exists");
        }

        Saga saga = resolveSaga(gameRequestDto.getSagaId(), userId);
        Game parentGame = resolveParentGame(gameRequestDto.getParentGameId(), userId);
        // A new game is CONFIRMED and has no DLCs yet: only the base game itself can break a rule.
        validateParentGame(null, ReviewStatus.CONFIRMED, parentGame);
        Set<Genre> genres = resolveGenres(gameRequestDto.getGenreIds());

        Game game = Game.builder()
                .userId(userId)
                .name(gameRequestDto.getName())
                .developer(gameRequestDto.getDeveloper())
                .publisher(gameRequestDto.getPublisher())
                .releaseDate(gameRequestDto.getReleaseDate())
                .category(gameRequestDto.getCategory())
                .saga(saga)
                .parentGame(parentGame)
                .coverImageUrl(gameRequestDto.getCoverImageUrl())
                .reviewStatus(ReviewStatus.CONFIRMED)
                .genres(genres)
                .backlog(Boolean.TRUE.equals(gameRequestDto.getBacklog()))
                .build();

        gameRepository.save(game);
        return gameMapper.toResponseDto(game, GameExperienceStats.EMPTY);
    }

    @Override
    @Transactional
    public GameResponseDto update(Long id, GameRequestDto gameRequestDto, Long userId) {
        // Ownership first: a game that isn't the caller's must be a plain 404, whatever the payload.
        Optional<Game> gameOptional = gameRepository.findByIdAndUserId(id, userId);
        if (gameOptional.isEmpty()) {
            throw new ResourceNotFoundException("Game not found");
        }

        if (gameRepository.existsByUserIdAndNameIgnoreCaseAndIdNot(userId, gameRequestDto.getName(), id)) {
            throw new DuplicateResourceException("Game already exists");
        }

        Saga saga = resolveSaga(gameRequestDto.getSagaId(), userId);
        Game game = gameOptional.get();
        Game parentGame = resolveParentGame(gameRequestDto.getParentGameId(), userId);
        validateParentGame(game, game.getReviewStatus(), parentGame);
        Set<Genre> genres = resolveGenres(gameRequestDto.getGenreIds());

        game.forgetEditedImportedValues(gameRequestDto.getName(), gameRequestDto.getCoverImageUrl());
        game.setName(gameRequestDto.getName());
        game.setDeveloper(gameRequestDto.getDeveloper());
        game.setPublisher(gameRequestDto.getPublisher());
        game.setReleaseDate(gameRequestDto.getReleaseDate());
        game.setCategory(gameRequestDto.getCategory());
        game.setSaga(saga);
        game.setParentGame(parentGame);
        game.setCoverImageUrl(gameRequestDto.getCoverImageUrl());
        game.setGenres(genres);
        if (gameRequestDto.getBacklog() != null) {
            game.setBacklog(gameRequestDto.getBacklog());
        }

        // Flush now: @UpdateTimestamp is applied at flush, and the response below must carry it.
        gameRepository.saveAndFlush(game);
        return gameMapper.toResponseDto(game, gameExperienceStatsCalculator.forGame(id, userId));
    }

    @Override
    @Transactional
    public void delete(Long id, Long userId) {
        Optional<Game> game = gameRepository.findByIdAndUserId(id, userId);
        if (game.isPresent()) {
            gameRepository.delete(game.get());
        } else {
            throw new ResourceNotFoundException("Game not found");
        }
    }

    private Saga resolveSaga(Long sagaId, Long userId) {
        if (sagaId == null) {
            return null;
        }
        return sagaRepository.findByIdAndUserId(sagaId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Saga not found"));
    }

    /** The base game of a DLC, like the saga: a missing or other user's game is a plain 404. */
    private Game resolveParentGame(Long parentGameId, Long userId) {
        if (parentGameId == null) {
            return null;
        }
        return gameRepository.findByIdAndUserId(parentGameId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Game not found"));
    }

    /**
     * DLCs are one level of library games: the base game is CONFIRMED, not the game itself and not a DLC;
     * the DLC is CONFIRMED and has no DLCs of its own. {@code game} is null on create.
     */
    private void validateParentGame(Game game, ReviewStatus gameStatus, Game parentGame) {
        if (parentGame == null) {
            return;
        }
        if (game != null && parentGame.getId().equals(game.getId())) {
            throw invalidParent(PARENT_IS_SELF);
        }
        if (parentGame.getReviewStatus() != ReviewStatus.CONFIRMED) {
            throw invalidParent(PARENT_NOT_CONFIRMED);
        }
        if (parentGame.getParentGame() != null) {
            throw invalidParent(PARENT_IS_DLC);
        }
        if (gameStatus != ReviewStatus.CONFIRMED) {
            throw invalidParent(DLC_NOT_CONFIRMED);
        }
        if (game != null && gameRepository.existsByParentGameId(game.getId())) {
            throw invalidParent(GAME_HAS_DLCS);
        }
    }

    private static InvalidRequestException invalidParent(String reason) {
        return new InvalidRequestException(INVALID_PARENT_GAME, Map.of(PARENT_GAME_FIELD, reason));
    }

    private Set<Genre> resolveGenres(Set<Long> genreIds) {
        if (genreIds == null || genreIds.isEmpty()) {
            return new HashSet<>();
        }
        List<Genre> foundGenres = genreRepository.findAllById(genreIds);
        if (foundGenres.size() != genreIds.size()) {
            throw new ResourceNotFoundException("Genre not found");
        }
        return new HashSet<>(foundGenres);
    }
}
