package com.estebanmm13.pytra_api.auth.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * PKCE (RFC 7636, S256 only) between the Android app and this API. The one-time code comes back through a custom
 * URL scheme, which another installed app can register too: with a challenge, whoever intercepts the code cannot
 * exchange it without the verifier, which never leaves the app that started the login.
 */
public final class Pkce {

    /** Query param of the login URL that carries the challenge. */
    public static final String CHALLENGE_PARAM = "code_challenge";

    /** Stored instead of a malformed challenge: no verifier hashes to it, so the login fails instead of going unprotected. */
    static final String UNMATCHABLE = "invalid";

    private static final Pattern CHALLENGE = Pattern.compile("[A-Za-z0-9_-]{43}");

    private Pkce() {
    }

    /** The challenge to keep for a login; null when the client sent none. */
    static String sanitizeChallenge(String challenge) {
        if (challenge == null) {
            return null;
        }
        return CHALLENGE.matcher(challenge).matches() ? challenge : UNMATCHABLE;
    }

    /**
     * Whether the exchange may go on: the verifier hashes to the challenge, or there is neither. A verifier for a
     * code issued without a challenge is refused too: that code comes from a login the client did not start.
     */
    public static boolean matches(String challenge, String verifier) {
        if (challenge == null || verifier == null) {
            return challenge == null && verifier == null;
        }
        return MessageDigest.isEqual(challenge.getBytes(StandardCharsets.US_ASCII),
                challengeOf(verifier).getBytes(StandardCharsets.US_ASCII));
    }

    static String challengeOf(String verifier) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
