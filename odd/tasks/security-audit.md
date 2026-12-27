# Security audit fixes (audit of 2026-12-26)

Objective: fix every finding of the read-only audit noted in Engram `pytra/security-audit-2026-12`.
Branches: `fix/security-audit` in pytra-api and pytra-web. Delivery: ask-on-risk; no push or deploy without the owner's word. Runners: `./mvnw test` (api), `npx ng test --watch=false` (web).

## Specs

- S1 (high) "Bump Spring Boot 4.1.0 to 4.1.4": jackson-core 3.1.4 parses long numbers in quadratic time (GHSA-p6pp-m3f8-5c89). Regression test.
- S2 "Public GET /api/v1/covers/thumb: add per-IP limit and shorten the 10 s slot wait"; "consider lowering the 4096x4096 decode cap".
- S3 "Android OAuth returns the one-time code through a custom scheme without PKCE; another app could intercept it."
- S4 "Steam link state is not bound to the browser: a victim opening an attacker's link links their Steam to the attacker's account and is signed into it."
- S5 "Android allowBackup=true: set false plus extraction rules".
- S6 "POST /genres: no size, rate or total limit; reuse the approach of PlatformCreationGuard."
- S7 "Passwords over 72 BYTES make BCryptPasswordEncoder.encode throw": validate the maximum in bytes, not characters.
- S8 "Web nginx: add HSTS to every location, bump nginx 1.27".
- S9 "npm audit fix without --force"; "Dependabot in both repos".
- S10 "stats queries load whole Experience entities including summary/pros/cons/notes, projections would avoid it".

## Tasks

- [x] T1 [S1] api: Spring Boot 4.1.4 — inline — api f027d9c
- [x] T2 [S2] api: thumbnail limits — inline — api 0f54999
- [x] T3 [S6] api + web messages: genre limits — inline — api 722a3b4, web 04528f0
- [x] T4 [S7] api + web: password byte limit — inline — api c720435, web 04528f0
- [x] T5 [S3] api + web: PKCE for the app's Google login — inline — api 4f07090, web 910cdb2
- [x] T6 [S4] api + web: Steam link confirmed by the signed-in user — inline — api 17df3ab, web 910cdb2
- [x] T7 [S10] api: stats without the run texts — inline — api 4f395d4
- [x] T8 [S5,S8] web: Android backup, HSTS, nginx — inline — web e305cc1
- [x] T9 [S9] both: npm audit fix, Dependabot — inline — web 5470224 + 14d481a, api 169eadd

## Design notes

- S3: the app sends `code_challenge` (S256) when it opens the login and `codeVerifier` when it exchanges the code. A code issued with a challenge needs its verifier; a verifier sent for a code without a challenge is refused, so a foreign code cannot be injected either. Apps installed before this keep working without PKCE.
- S4: the Steam callback links nothing and issues no session. It returns a one-time `linkCode`, and the client confirms it at `POST /integrations/steam/complete` with its own JWT; only the user who started the link can. Apps installed before this show "link failed" when linking Steam until they are updated (linked accounts keep syncing).

## Log

- L1 (2026-12-27) User: "revisa engram y haz toda la lista de tareas de optimizacion y mejoras apuntadas". The older pending note `pytra/pending-token-cleanup-job` was already done (`ExpiredTokenPurgeScheduler`). The product roadmap in `production-readiness.md` is not part of the list, except the items the audit names (T5, T6, T7 there).
- L2 (2026-12-27) No Docker on this machine: integration tests run against a throwaway local Postgres 18.7. Baseline on master: 1421 tests, 0 failures.
- L3 (2026-12-27) RED seen for T1 (number parsing times out on 4.1.0) and for the year rankings test of T7; the other tests were written with the code. API: 1446 tests, 0 failures. Web: 1718 tests, 0 failures, production build ok.
- L4 (2026-12-27) T7: `GameRankingInsights` matched the runs of two queries by identity, which only worked with managed entities; it now loads them once.
- L5 (2026-12-27) T8: headers checked with nginx 1.30.9 on Windows (every location answers with HSTS). Not checked here: the Docker image (no Docker) and the Android build (no Android SDK), only that the XML files parse.
- L6 (2026-12-27) T9: `npm audit` went from 23 to 11 advisories; the rest need `--force` and hang from `@capacitor/assets`, a development tool.
- L7 (2026-12-27) Independent verifier over master...HEAD of both repos: no blockers; 49 stats and library responses equal on master and on the branch. Before deploying: API and web together, and check that production has fewer genres than `GENRES_MAX_TOTAL` (200). Native review not run: `gentle-ai` stops at `managed_assets_outdated` until the owner runs `gentle-ai sync`.
