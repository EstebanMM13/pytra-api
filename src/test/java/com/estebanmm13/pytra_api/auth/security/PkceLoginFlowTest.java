package com.estebanmm13.pytra_api.auth.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

import static org.assertj.core.api.Assertions.assertThat;

/** The challenge sent when the login starts reaches the success handler of the same login. */
class PkceLoginFlowTest {

    private static final String CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

    private final MobileAwareAuthorizationRequestResolver resolver = new MobileAwareAuthorizationRequestResolver(
            new InMemoryClientRegistrationRepository(CommonOAuth2Provider.GOOGLE.getBuilder("google")
                    .clientId("id").clientSecret("secret").build()));

    @Test
    void theChallengeTravelsFromTheStartToTheCallback() {
        assertThat(challengeAtTheCallback("android", CHALLENGE)).isEqualTo(CHALLENGE);
        assertThat(challengeAtTheCallback("android", null)).isNull();
        assertThat(challengeAtTheCallback(null, null)).isNull();
    }

    @Test
    void aMalformedChallengeNeverMatchesInsteadOfBeingDropped() {
        String stored = challengeAtTheCallback("android", "too-short");

        assertThat(stored).isNotNull();
        assertThat(Pkce.matches(stored, null)).isFalse();
        assertThat(Pkce.matches(stored, "too-short")).isFalse();
    }

    private String challengeAtTheCallback(String client, String challenge) {
        MockHttpServletRequest start = new MockHttpServletRequest("GET", "/oauth2/authorization/google");
        start.setServletPath("/oauth2/authorization/google");
        if (client != null) start.setParameter("client", client);
        if (challenge != null) start.setParameter("code_challenge", challenge);
        OAuth2AuthorizationRequest authorizationRequest = resolver.resolve(start);
        MobileFlagAuthorizationRequestRepository repository = new MobileFlagAuthorizationRequestRepository();
        repository.saveAuthorizationRequest(authorizationRequest, start, new MockHttpServletResponse());

        MockHttpServletRequest callback = new MockHttpServletRequest("GET", "/login/oauth2/code/google");
        callback.setSession(start.getSession());
        callback.setParameter("state", authorizationRequest.getState());
        repository.removeAuthorizationRequest(callback, new MockHttpServletResponse());

        assertThat(MobileFlagAuthorizationRequestRepository.isMobileFlow(callback)).isEqualTo(client != null);
        return MobileFlagAuthorizationRequestRepository.codeChallenge(callback);
    }
}
