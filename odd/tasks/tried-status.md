# Tried run status (PROBADO)

Objective: a fourth run status, PROBADO ("lo he probado y ya está"), next to EN_CURSO, COMPLETADO and ABANDONADO.
Branches: `feat/tried-status` in pytra-api, pytra-web and pytra-obsidian. Delivery: ask-on-risk. Runners: `./mvnw test` (api), `ng test` (web), `npm test` (obsidian).

## Specs

- S1. "añadir un estado nuevo a parte de En curso, Completado o Abandonado ... que refleje que lo he probado y ya está porque poner como Abandonado un juego al que le he dedicado 1 hora y no me ha convencido me parece muy radical" → name chosen: "probado mismo" (PROBADO, "Probado"; en: "Tried").
- S2. Colour: "mira pon el azul que tu digas y ya" → sky blue, `#7cc4f0` (dark) / `#1d6a9a` (light), with a tinted background like the other statuses.
- S3. "crea un icono como los demás": a status icon in the v4 style (circle + accent detail), added to the icon source `pytra-datos/iconos v4/iconos-v4.js` and to `icons.ts`.
- S4. "en las pantallas donde sale para editar el estado que salga En curso, Completado, etc y su icono" (the run form "Editar partida" / new run): each status option shows its icon.
- S5. "ten cuidado como agregas el nuevo porque igual lo dejas feo sobretodo en el apk y en movil": four options must stay readable on phones (no truncated labels).
- S6. Stats (recommendation accepted: "si con tu recomendación que es lo que yo queria, añades mas estadisticas"): PROBADO counts as neither completed nor abandoned; its own counter ("Probados: N") in the stats summary, the completion stats and the year page; out of the finish rate and the abandonment per genre; its hours count in the totals like any run. On the year page its role is its own (TRIED) when its end falls in the year.
- S7. Assumption A1: the library gets a "Probados" status tab; an end date never turns a PROBADO run into COMPLETADO (same as ABANDONADO).
- S8. Assumption A2: the Obsidian plugin maps PROBADO to "Probado".

## Tasks

- T1 [S1,S6] API: enum, totals/summary/year/completion `triedCount`, YearRunRole TRIED, tests — inline — done f6778bd (RED compile, GREEN 57 focused; full suite 1370 run, 0 failures, 379 Docker-only errors)
- T2 [S1-S7] Web: model, colour tokens, icon, status pill, segmented icons in the run form, library tab, years page, stats counters, i18n, tests — inline — done pytra-web e9dc2ac (RED compile, GREEN 138/138 files, prod build ok)
- T3 [S8] Obsidian plugin mapping + test — inline — done pytra-obsidian 690bc5b (RED observed, GREEN 71/71, typecheck ok)

Route evidence: no Writer trigger (web depends on the API contract; each unit is small); parent writes inline.
Risk: none (requested additive enum value). Advisory: an APK/web build older than this one has no tone for PROBADO and breaks where such a run is shown, so update the APK before using the status.

## Log

- L1 (2026-12-06) User: "Quiero hacer una modificación me gustaria añadir un estado nuevo a parte de En curso, Completado o Abandonado. Quiero agregar uno que se llame tipo Prueba o Ojeadita o algo asi que refleje que lo he probado y ya está porque poner como Abandonado un juego al que le he dedicado 1 hora y no me ha convencido me parece muy radical. Dame nombres para este nuevo estado" → "probado mismo y si el color amarillo /naranja no está cogido usa ese y crea un icono como los demás, y me gustaria que en las pantallas donde sale para editar el estado que salga En curso, Completado, etc y su icono a estas pantallas me refiero [Editar partida] y ten cuidado como agregas el nuevo porque igual lo dejas feo sobretodo en el apk y en movil" → yellow/orange is taken (gold ratings/platinum, amber 6-7 ratings, danger) → "y que crees de un marron o un rosa o algo tipo #8A0447" → "mira pon el azul que tu digas y ya" → "si con tu recomendación que es lo que yo queria, añades mas estadisticas".
- L2 (2026-12-06) Icon `circleEye` (circle + chamfered eye) added to `pytra-datos/iconos v4/iconos-v4.js`, `svg/ui/circle-eye.svg` and both `icons.ts`. Colour tokens `--pt-tried` #7cc4f0 / #1d6a9a, `--pt-tried-bg` #1c2e3a / #d6e8f3. Segmented options take an optional icon; the run form passes each status icon in its status colour. Years page: 8 stat cards, grid 2 cols (phone) / 4 (sm) / 8 (xl); the hours card no longer spans two columns on phones. Visual check: built CSS rendered in headless Edge at 328 px and 820 px, dark and light: 2x2 on phones, one row on desktop, no truncation.
- L3 (2026-12-06) RDD assess: api and web medium, review_due false (under_budget). Nothing pushed or deployed; pytra-datos demo SQL not updated.
