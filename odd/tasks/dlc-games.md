# DLC games

Objective: a DLC is a game that belongs to a base game. It keeps its own page and data, appears inside its base game, and its hours count toward that base game in stats.
Branches: pytra-api `feat/dlc-games`, pytra-web `feat/dlc-games` (both from master). Delivery: ask-on-risk. Runners: `./mvnw test` (api; Testcontainers ITs need Docker, not available locally: CI runs them), `npx ng test --watch=false` and `npx ng build` (web).

## Specs

- S1 User request: "hasta ahora estaba jugando ciertos DLCs de juegos como juegos separados, me gustaria como hacerlo parte del juego ... por ejemplo dentro de poco sale el DLC de Silksong y no se si podré añadirlo como juego a parte tal como hice con Echoes of the eye de Outer wilds o Valhalla de Gow Ragnarok pero me gustaria como que formarán parte del juego, aunque siga algo diferente".
- S2 "que la portada y todo eso no se pierda, que en el juego base salga un apartado de DLC y que al darle entre al DLC". A DLC is a normal game with an optional base game (`parentGameId`): it keeps its own page, cover, runs, rating, dates and diary. Its page shows a link "DLC de <base>" back to the base game.
- S3 Agreed design (user answered "si" to it): when creating or editing a game there is an option "Es un DLC de…" with a searchable picker of library games. Existing games (Echoes of the Eye, Valhalla) become DLCs by editing them; nothing is lost.
- S4 Base game page: a "DLC" section with each DLC's cover, hours and status, each one opening the DLC page. The base game's hours show the total with the breakdown: base game hours and each DLC's hours.
- S5 Library: DLCs do not appear as their own cards; the base game's card shows a "+N DLC" mark. Searching a DLC's name finds its base game.
- S6 Stats: "aunque sea un dlc es parte de ese juego por lo que en las estadisiticas sus horas y tal se sumen pero que haya diferencia". DLC hours always count in totals, year, month, diary and platform stats (already true). In game rankings (most played singleplayer/online, game rankings insights, year most played) the DLC does not appear on its own: its hours are added to its base game.
- S7 The DLC rating stays its own: it does not change the base game's rating or average.
- S8 Integrity (assumption): only confirmed (library) games can be a base or a DLC; a base game must belong to the same user, cannot be itself or a DLC; a game that has DLCs cannot become a DLC. Violations answer 400 (other user's or missing base game: 404, like sagas).
- S9 Assumption: deleting a base game keeps its DLCs as standalone games (FK ON DELETE SET NULL, like sagas). Game counts in stats count base games only.

## Tasks

- [x] T1 S2-S3, S6-S9 API: V48 `games.parent_game_id`, request/response fields, validation, stats folding, export field — delegated (Writer trigger: parallel with T2, disjoint repos, each several files). Risk: item 1 (new migration on games). Commits aa8a59f (model, validation, exports), 2307e52 (stats folding, DLC ITs).
- [x] T2 S2-S5 web: edit dialog picker, base page DLC section and hours breakdown, DLC page back link, library hiding/badge/search — delegated (Writer trigger: parallel with T1). Commit web f1ddd5d.

## Log

- L1 (2026-12-03) User request verbatim in S1; clarifications in S2 and S6; answered "si" to the design in S3-S6 (library hides DLCs with "+N DLC", rankings fold DLC hours into the base game, DLC rating separate).
- L2 (2026-12-03) Code map: saga relation (`Game.saga`, `GameServiceImpl.resolveSaga`, V7 ON DELETE SET NULL) is the precedent; latest migration V47; rankings key by game id in `StatsServiceImpl.getMostPlayedSingleplayer/Online`, `InsightSources.confirmedGameFacts`, `GameRankingInsights`, `YearHighlightsCalculator`; web library visibility `isLibraryGame` (library.logic.ts:78), search `matchesText` (:197), cards inline in games.html.
- L3 (2026-12-03) T2 done by delegated writer: web f1ddd5d. Reported ng test 1347/0, build clean (budget warning unchanged). Library card hours stay own hours (S4 only asks base page total); badge without icon.
- L4 (2026-12-03) T1 done by delegated writer: api aa8a59f + 2307e52. Unit tests RED then GREEN (GameServiceImplParentTest, StatsServiceImplDlcTest, YearHighlightsDlcTest, DLC cases in StatsGameRankingsTest, StatsServiceImplYearOnlineTest, AccountExportWriterTest, ObsidianExportServiceTest). `./mvnw -B test`: 1187 run, 0 failures, 198 errors all in Testcontainers context classes (no Docker locally); new ITs DlcGamesIntegrationTests (5) and TenantIsolationTests.otherUserCannotUseForeignGameAsBaseGame run in CI only. 400 code INVALID_PARENT_GAME with fieldErrors.parentGameId in PARENT_NOT_CONFIRMED, PARENT_IS_SELF, PARENT_IS_DLC, GAME_HAS_DLCS, DLC_NOT_CONFIRMED. Decisions: longest runs still list DLC runs (a run list, not a game list); saga/genre stats count the base game once under its own saga/genres with DLC hours; year online games add DLC diary days to the base (a day both were played counts twice); pending-game confirm (platformsync, outside T1 surface) ignores parentGameId.
- L5 (2026-12-03) Independent verifier (item 1, V48): S2-S9 PASS, no blockers. api ./mvnw test 0 failures (Docker-only errors), web 1347 passed. Advisories: most-days-played drops DLC days; year topSagas/topGenres use DLC's own saga/genres; nesting not DB-enforced; INVALID_PARENT_GAME shows generic toast. Next: user decision to merge to master (CI runs ITs), deploy api+web, APK tag.
- L6 (2026-12-03) User: "no, resuelve los problemas menores y luego despliega". Fixed: most-days-played folds DLC diary days into the base (distinct days; api f0388fa); web card hours include DLC hours and INVALID_PARENT_GAME rules get their own message (web commit after f1ddd5d). web 1349 passed, build OK. Merged both to master and deployed.
