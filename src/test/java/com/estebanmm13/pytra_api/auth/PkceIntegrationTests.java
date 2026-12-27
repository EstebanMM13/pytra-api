package com.estebanmm13.pytra_api.auth;

import com.estebanmm13.pytra_api.AbstractIntegrationTest;
import com.estebanmm13.pytra_api.auth.security.ExchangeCodeIssuer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A one-time code issued for an app login with PKCE is only good for the app that started that login. */
class PkceIntegrationTests extends AbstractIntegrationTest {

    // The example pair of RFC 7636, appendix B.
    private static final String VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    private static final String CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

    @Autowired
    private ExchangeCodeIssuer issuer;

    @Test
    void anInterceptedCodeIsUselessAndStillWorksForItsApp() throws Exception {
        String code = issuer.issueFor(createVerifiedUser("pkce"), CHALLENGE);

        exchange(code, null).andExpect(status().isBadRequest());
        exchange(code, VERIFIER + "x").andExpect(status().isBadRequest());
        exchange(code, VERIFIER).andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
        exchange(code, VERIFIER).andExpect(status().isBadRequest());
    }

    @Test
    void clientsWithoutPkceKeepWorking() throws Exception {
        exchange(issuer.issueFor(createVerifiedUser("nopkce"), null), null).andExpect(status().isOk());
    }

    @Test
    void aCodeFromALoginTheAppDidNotStartIsRefused() throws Exception {
        exchange(issuer.issueFor(createVerifiedUser("foreign"), null), VERIFIER).andExpect(status().isBadRequest());
    }

    private ResultActions exchange(String code, String verifier) throws Exception {
        String json = verifier == null
                ? "{\"code\": \"" + code + "\"}"
                : "{\"code\": \"" + code + "\", \"codeVerifier\": \"" + verifier + "\"}";
        return mockMvc.perform(post("/api/v1/auth/exchange-code").contentType(MediaType.APPLICATION_JSON).content(json));
    }
}
