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

- T1 [S1,S6] API: enum, totals/summary/year/completion `triedCount`, YearRunRole TRIED, tests — inline — pending
- T2 [S1-S7] Web: model, colour tokens, icon, status pill, segmented icons in the run form, library tab, years page, stats counters, i18n, tests — inline — pending
- T3 [S8] Obsidian plugin mapping + test — inline — pending

Route evidence: no Writer trigger (web depends on the API contract; each unit is small); parent writes inline.
Risk: item 3 (a new enum value in responses older web/APK builds consume: an old client does not know PROBADO).

## Log

- L1 (2026-12-06) User: "Quiero hacer una modificación me gustaria añadir un estado nuevo a parte de En curso, Completado o Abandonado. Quiero agregar uno que se llame tipo Prueba o Ojeadita o algo asi que refleje que lo he probado y ya está porque poner como Abandonado un juego al que le he dedicado 1 hora y no me ha convencido me parece muy radical. Dame nombres para este nuevo estado" → "probado mismo y si el color amarillo /naranja no está cogido usa ese y crea un icono como los demás, y me gustaria que en las pantallas donde sale para editar el estado que salga En curso, Completado, etc y su icono a estas pantallas me refiero [Editar partida] y ten cuidado como agregas el nuevo porque igual lo dejas feo sobretodo en el apk y en movil" → yellow/orange is taken (gold ratings/platinum, amber 6-7 ratings, danger) → "y que crees de un marron o un rosa o algo tipo #8A0447" → "mira pon el azul que tu digas y ya" → "si con tu recomendación que es lo que yo queria, añades mas estadisticas".
