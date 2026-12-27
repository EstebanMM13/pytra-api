package com.estebanmm13.pytra_api.steamsync;

import com.estebanmm13.pytra_api.AbstractIntegrationTest;
import com.estebanmm13.pytra_api.auth.model.User;
import com.estebanmm13.pytra_api.steamsync.client.SteamWebApiClient;
import com.estebanmm13.pytra_api.steamsync.model.SteamLink;
import com.estebanmm13.pytra_api.steamsync.openid.SteamOpenIdService;
import com.estebanmm13.pytra_api.steamsync.repository.SteamLinkRepository;
import com.estebanmm13.pytra_api.steamsync.service.SteamLinkService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The callback proves which Steam account it is; only the signed-in user who started the flow can link it. */
class SteamLinkConfirmationIntegrationTests extends AbstractIntegrationTest {

    @MockitoBean
    private SteamOpenIdService steamOpenIdService;
    @MockitoBean
    private SteamWebApiClient steamWebApiClient;
    @Autowired
    private SteamLinkRepository steamLinkRepository;
    @Autowired
    private SteamLinkService steamLinkService;

    private User alice;
    private String steamId;

    @BeforeEach
    void setUp() {
        alice = createVerifiedUser("linkalice");
        steamId = "7656119" + ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L);
        when(steamOpenIdService.verify(any(), any())).thenReturn(true);
        when(steamOpenIdService.extractSteamId64(any())).thenReturn(steamId);
        when(steamWebApiClient.getPersonaName(steamId)).thenReturn("Alice");
    }

    @Test
    void theUserWhoStartedTheFlowConfirmsItOnce() throws Exception {
        String code = callbackCode();
        assertThat(steamLinkRepository.findByUserId(alice.getId())).as("the callback links nothing").isEmpty();

        complete(alice, code).andExpect(status().isNoContent());

        SteamLink link = steamLinkRepository.findByUserId(alice.getId()).orElseThrow();
        assertThat(link.getSteamId()).isEqualTo(steamId);
        assertThat(link.getPersonaName()).isEqualTo("Alice");
        complete(alice, code).andExpect(status().isBadRequest());
    }

    @Test
    void aVictimOfSomeoneElsesLinkNeitherLinksNorSignsIn() throws Exception {
        User victim = createVerifiedUser("linkvictim");
        String code = callbackCode();

        complete(victim, code).andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/integrations/steam/complete").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\": \"" + code + "\"}")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/auth/exchange-code").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\": \"" + code + "\"}")).andExpect(status().isBadRequest());

        assertThat(steamLinkRepository.findByUserId(alice.getId())).isEmpty();
        assertThat(steamLinkRepository.findByUserId(victim.getId())).isEmpty();
    }

    @Test
    void theStartingStateIsNotALinkCodeNorTheOtherWayRound() throws Exception {
        complete(alice, steamLinkService.createLinkState(alice.getId())).andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/integrations/steam/callback").param("state", callbackCode()))
                .andExpect(result -> assertThat(result.getResponse().getRedirectedUrl())
                        .contains("error=steam_link_failed"));
    }

    @Test
    void anAccountLinkedToAnotherUserIsAConflict() throws Exception {
        steamLinkService.upsertLink(createVerifiedUser("linkowner").getId(), steamId, "Owner");

        complete(alice, callbackCode())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("STEAM_ACCOUNT_ALREADY_LINKED"));
    }

    private String callbackCode() throws Exception {
        String url = mockMvc.perform(get("/api/v1/integrations/steam/callback")
                        .param("state", steamLinkService.createLinkState(alice.getId())))
                .andExpect(status().isFound()).andReturn().getResponse().getRedirectedUrl();
        var params = UriComponentsBuilder.fromUriString(url).build().getQueryParams();
        assertThat(params.getFirst("next")).isEqualTo("steam");
        assertThat(params).doesNotContainKey("code");
        return params.getFirst("linkCode");
    }

    private ResultActions complete(User user, String code) throws Exception {
        return performAs(bearer(user), post("/api/v1/integrations/steam/complete"), "{\"code\": \"" + code + "\"}");
    }
}
