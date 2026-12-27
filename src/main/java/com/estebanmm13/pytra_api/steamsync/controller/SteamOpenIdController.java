package com.estebanmm13.pytra_api.steamsync.controller;

import com.estebanmm13.pytra_api.auth.security.ClientRedirects;
import com.estebanmm13.pytra_api.auth.security.CurrentUserResolver;
import com.estebanmm13.pytra_api.config.UrlNormalizer;
import com.estebanmm13.pytra_api.error.InvalidTokenException;
import com.estebanmm13.pytra_api.error.SteamIntegrationException;
import com.estebanmm13.pytra_api.steamsync.client.SteamWebApiClient;
import com.estebanmm13.pytra_api.steamsync.dto.SteamLinkCompleteRequestDto;
import com.estebanmm13.pytra_api.steamsync.openid.SteamOpenIdService;
import com.estebanmm13.pytra_api.steamsync.service.SteamLinkService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.Map;

/**
 * "Conectar Steam" para un usuario que YA tiene sesión en Pytra — no es un
 * método de login alternativo (a diferencia de Google). El userId viaja a
 * través de la redirección externa a steamcommunity.com dentro de un token
 * de estado de un solo uso (SteamLinkState), nunca en claro.
 *
 * <p>The state alone does not prove who is at the browser: it can be sent to someone else. So the callback only
 * verifies the Steam account and hands out a one-time code; the link is made at {@code /complete}, authenticated,
 * and only for the user who started the flow. The flow never issues a session.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/integrations/steam")
@RequiredArgsConstructor
public class SteamOpenIdController {

    private static final String CALLBACK_PATH = "/api/v1/integrations/steam/callback";

    /** Fixed error value sent to the client callback (the client maps it to a message). */
    static final String LINK_FAILED_ERROR = "steam_link_failed";

    private String publicApiUrl;

    private final CurrentUserResolver currentUserResolver;
    private final SteamOpenIdService steamOpenIdService;
    private final SteamLinkService steamLinkService;
    private final SteamWebApiClient steamWebApiClient;
    private final ClientRedirects clientRedirects;

    @Value("${app.public-api-url}")
    void setPublicApiUrl(String publicApiUrl) {
        this.publicApiUrl = UrlNormalizer.normalizeBaseUrl(publicApiUrl);
    }

    /**
     * Paso 1, autenticado vía XHR (lleva el JWT en el header Authorization,
     * como cualquier otra llamada). Emite el token de estado de un solo uso
     * para el userId actual. El frontend lo recoge y lo pasa como query param
     * en la navegación de página completa a /login — que SÍ puede llevar
     * query params, a diferencia del header Authorization, que un
     * window.location.href normal nunca envía.
     */
    @PostMapping("/connect-token")
    public ResponseEntity<Map<String, String>> connectToken() {
        Long userId = currentUserResolver.getCurrentUserId();
        String state = steamLinkService.createLinkState(userId);
        return ResponseEntity.ok(Map.of("token", state));
    }

    /**
     * Paso 2, navegación de página completa (no XHR) hacia Steam. Pública a
     * propósito: el navegador no adjunta el header Authorization en una
     * navegación normal, así que la identidad del usuario viaja en el
     * parámetro `state` ya emitido por /connect-token, no por sesión.
     */
    @GetMapping("/login")
    public ResponseEntity<Void> login(@RequestParam String state,
                                      @RequestParam(required = false) String client) {
        // Encoded so a crafted `state` cannot inject extra query params into return_to.
        UriComponentsBuilder returnToBuilder = UriComponentsBuilder
                .fromUriString(callbackUrl())
                .queryParam("state", state);
        if (ClientRedirects.isMobileClient(client)) {
            // Embedded in openid.return_to, which Steam signs; the callback reads it back from
            // the verified return_to (see SteamOpenIdService#verify), not from the raw query.
            returnToBuilder.queryParam("client", ClientRedirects.MOBILE_CLIENT);
        }
        String returnTo = returnToBuilder.build().encode().toUriString();
        String redirectUrl = steamOpenIdService.buildLoginRedirectUrl(returnTo, publicApiUrl);

        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(redirectUrl)).build();
    }

    /**
     * Always ends in a redirect to the client callback, never in a raw error page on the API
     * domain: any failure (bad state, failed verification, Steam down) maps to a
     * fixed {@code error} value. {@code next=steam} makes the client land back on /steam.
     */
    @GetMapping("/callback")
    public ResponseEntity<Void> callback(@RequestParam Map<String, String> allParams) {
        // Unverified hint, used only for error redirects before verification succeeds.
        // It can only select between the two configured targets (web / app), never a free URL.
        boolean mobile = ClientRedirects.isMobileClient(allParams.get("client"));
        try {
            Long userId = steamLinkService.consumeLinkState(allParams.get("state"));

            if (!steamOpenIdService.verify(allParams, callbackUrl())) {
                return redirectToFrontendWithError(mobile, LINK_FAILED_ERROR);
            }
            // From here on, trust only the client embedded in the signed return_to.
            mobile = ClientRedirects.isMobileClient(
                    steamOpenIdService.returnToParam(allParams.get("openid.return_to"), "client"));

            String steamId64 = steamOpenIdService.extractSteamId64(allParams.get("openid.claimed_id"));
            if (steamId64 == null) {
                return redirectToFrontendWithError(mobile, LINK_FAILED_ERROR);
            }

            String linkCode = steamLinkService.createLinkCode(userId, steamId64);
            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(URI.create(clientRedirects.callbackWithSteamLinkCode(mobile, linkCode)))
                    .build();

        } catch (InvalidTokenException e) {
            log.warn("Steam link callback rejected: {}", e.getMessage());
            return redirectToFrontendWithError(mobile, LINK_FAILED_ERROR);
        } catch (Exception e) {
            // Class name only: HTTP-layer messages may include Steam URLs.
            log.warn("Steam link callback failed: {}", e.getClass().getSimpleName());
            return redirectToFrontendWithError(mobile, LINK_FAILED_ERROR);
        }
    }

    /**
     * Paso 3, autenticado: el cliente devuelve el {@code linkCode} del callback con su propia sesión.
     * 400 if the code is invalid, used, expired or of another user; 409 STEAM_ACCOUNT_ALREADY_LINKED or
     * SYNC_IN_PROGRESS (switching to another Steam account while a sync of the current one is running).
     */
    @PostMapping("/complete")
    public ResponseEntity<Void> complete(@Valid @RequestBody SteamLinkCompleteRequestDto request) {
        Long userId = currentUserResolver.getCurrentUserId();
        String steamId64 = steamLinkService.consumeLinkCode(userId, request.code());
        try {
            steamLinkService.upsertLink(userId, steamId64, fetchPersonaName(steamId64));
        } catch (DataIntegrityViolationException e) {
            // Lost a race on uq_steam_links_steam_id against another user linking the same account.
            throw SteamIntegrationException.accountAlreadyLinked();
        }
        return ResponseEntity.noContent().build();
    }

    /** Persona name is cosmetic: never let a missing/invalid API key or a Steam outage break linking. */
    private String fetchPersonaName(String steamId64) {
        try {
            return steamWebApiClient.getPersonaName(steamId64);
        } catch (Exception e) {
            log.info("Steam persona name unavailable: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    private String callbackUrl() {
        return publicApiUrl + CALLBACK_PATH;
    }

    private ResponseEntity<Void> redirectToFrontendWithError(boolean mobile, String error) {
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(clientRedirects.callbackWithError(mobile, error, ClientRedirects.NEXT_STEAM)))
                .build();
    }
}
