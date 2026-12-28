package at.klausbetz.provider;

import jakarta.ws.rs.ext.RuntimeDelegate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.models.IdentityProviderSyncMode;
import org.keycloak.models.UserModel;
import org.keycloak.sessions.AuthenticationSessionModel;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import static at.klausbetz.provider.AppleTokenFixture.tokenResponse;
import static at.klausbetz.provider.AppleTokenFixture.trustingProvider;
import static at.klausbetz.provider.Stubs.stub;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class UnverifiedEmailTest {

    private AppleIdentityProviderConfig config;
    private AppleIdentityProvider provider;

    @BeforeAll
    static void installJaxRsRuntimeDelegate() {
        RuntimeDelegate.setInstance(new StubRuntimeDelegate());
    }

    @BeforeEach
    void setUp() {
        config = new AppleIdentityProviderConfig();
        config.setAlias("apple");
        config.setEnabled(true);
        config.setClientId("com.example.web");
        config.setTrustEmail(true);
        provider = trustingProvider(null, config);
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "\"true\""})
    void verifiedEmailIsKept(String verified) throws Exception {
        BrokeredIdentityContext identity = identity("\"email\":\"jane@example.com\",\"email_verified\":" + verified);

        assertEquals("jane@example.com", identity.getEmail());
        assertEquals("jane@example.com", identity.getUsername());
    }

    @ParameterizedTest
    @ValueSource(strings = {",\"email_verified\":false", ",\"email_verified\":\"false\"", ""})
    void unverifiedEmailIsIgnoredWhenEmailIsTrusted(String verifiedClaim) throws Exception {
        BrokeredIdentityContext identity = identity("\"email\":\"jane@example.com\"" + verifiedClaim);

        assertNull(identity.getEmail());
        assertEquals("user-1", identity.getId());
        assertEquals("user-1", identity.getUsername());
    }

    @Test
    void unverifiedEmailIsLeftToKeycloakWhenEmailIsNotTrusted() throws Exception {
        config.setTrustEmail(false);

        assertEquals("jane@example.com", identity("\"email\":\"jane@example.com\",\"email_verified\":false").getEmail());
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"email\":\"other@example.com\",\"email_verified\":false", "\"email\":\"other@example.com\"", "\"is_private_email\":false"})
    void returningUserKeepsStoredEmail(String claims) throws Exception {
        config.setSyncMode(IdentityProviderSyncMode.FORCE);
        Map<String, Object> stored = new HashMap<>(Map.of("Email", "jane@example.com", "EmailVerified", true));
        UserModel user = (UserModel) Proxy.newProxyInstance(UserModel.class.getClassLoader(), new Class<?>[] {UserModel.class},
                (proxy, method, args) -> method.getName().startsWith("set")
                        ? stored.put(method.getName().substring(3), args[0])
                        : stored.get(method.getName().replaceFirst("^(get|is)", "")));
        BrokeredIdentityContext identity = identity(claims);
        identity.setAuthenticationSession(stub(AuthenticationSessionModel.class, Map.of()));

        provider.updateBrokeredUser(null, null, user, identity);

        assertEquals(Map.of("Email", "jane@example.com", "EmailVerified", true), stored);
    }

    private BrokeredIdentityContext identity(String claims) throws Exception {
        return provider.getFederatedIdentity(null, tokenResponse(claims));
    }
}
