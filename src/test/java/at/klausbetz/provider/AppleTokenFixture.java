package at.klausbetz.provider;

import org.keycloak.common.util.Time;
import org.keycloak.jose.jws.JWSInput;
import org.keycloak.models.KeycloakSession;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

final class AppleTokenFixture {

    private AppleTokenFixture() {
    }

    static AppleIdentityProvider trustingProvider(KeycloakSession session, AppleIdentityProviderConfig config) {
        return new AppleIdentityProvider(session, config) {
            @Override
            protected boolean verify(JWSInput jws) {
                return true;
            }
        };
    }

    static String idToken(String claims) {
        String payload = "{\"iss\":\"https://appleid.apple.com\",\"aud\":\"com.example.web\",\"sub\":\"user-1\",\"exp\":"
                + (Time.currentTime() + 600) + "," + claims + "}";
        return encode("{\"alg\":\"RS256\",\"kid\":\"test\"}") + "." + encode(payload) + "." + encode("signature");
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    static String tokenResponse(String claims) {
        return "{\"access_token\":\"token\",\"id_token\":\"" + idToken(claims) + "\"}";
    }
}
