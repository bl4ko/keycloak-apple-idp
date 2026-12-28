package at.klausbetz.provider;

import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.ext.RuntimeDelegate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.OAuth2Constants;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.broker.provider.IdentityBrokerException;
import org.keycloak.common.crypto.CryptoIntegration;
import org.keycloak.common.crypto.CryptoProvider;
import org.keycloak.common.crypto.ECDSACryptoProvider;
import org.keycloak.common.util.Time;
import org.keycloak.connections.httpclient.HttpClientProvider;
import org.keycloak.events.Errors;
import org.keycloak.events.EventBuilder;
import org.keycloak.jose.jws.JWSInput;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.representations.JsonWebToken;
import org.keycloak.sessions.AuthenticationSessionModel;

import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.Map;
import java.util.stream.Stream;

import static at.klausbetz.provider.AppleTokenFixture.idToken;
import static at.klausbetz.provider.AppleTokenFixture.tokenResponse;
import static at.klausbetz.provider.AppleTokenFixture.trustingProvider;
import static at.klausbetz.provider.Stubs.stub;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenHardeningTest {

    private AppleIdentityProviderConfig config;

    @BeforeAll
    static void installRuntimeStubs() {
        RuntimeDelegate.setInstance(new StubRuntimeDelegate());
        ECDSACryptoProvider ecdsa = stub(ECDSACryptoProvider.class, Map.of("asn1derToConcatenatedRS", new byte[64]));
        CryptoIntegration.setProvider(stub(CryptoProvider.class, Map.of("getEcdsaCryptoProvider", ecdsa)));
    }

    @BeforeEach
    void setUp() {
        config = new AppleIdentityProviderConfig();
        config.setAlias("apple");
        config.setEnabled(true);
        config.setClientId("com.example.web");
    }

    @Test
    void getFederatedIdentity_unsignedUserFormDataNeverOverridesSignedClaims() throws Exception {
        String response = tokenResponse("\"email\":\"signed@example.com\",\"given_name\":\"Signed\"");
        String userForm = "{\"name\":{\"firstName\":\"Forged\",\"lastName\":\"Doe\"},\"email\":\"forged@example.com\"}";

        BrokeredIdentityContext identity = trustingProvider(null, config).getFederatedIdentity(userForm, response);

        assertEquals("signed@example.com", identity.getEmail());
        assertEquals("Signed", identity.getFirstName());
        assertEquals("Doe", identity.getLastName());
    }

    @Test
    void idTokenExchange_enforcesClaimFilter() {
        config.setFilteredByClaims(true);
        config.setClaimFilterName("email");
        config.setClaimFilterValue(".*@example\\.com");
        AppleIdentityProvider trusting = trustingProvider(null, config);

        BrokeredIdentityContext accepted = trusting.exchangeExternalImpl(
                new RecordingEvent(), idTokenExchange(idToken("\"email\":\"jane@example.com\"")));
        assertEquals("jane@example.com", accepted.getEmail());

        RecordingEvent event = new RecordingEvent();
        assertThrows(RuntimeException.class, () -> trusting.exchangeExternalImpl(
                event, idTokenExchange(idToken("\"email\":\"jane@other.org\""))));
        assertEquals(Errors.INVALID_TOKEN, event.error);
    }

    @Test
    void authorizationCodeExchange_recordsRejectedAppParameters() {
        RecordingEvent identifierEvent = new RecordingEvent();
        MultivaluedMap<String, String> foreignIdentifier = codeExchange();
        foreignIdentifier.putSingle("app_identifier", "com.evil.other");
        assertThrows(RuntimeException.class, () -> trustingProvider(null, config).exchangeExternalImpl(identifierEvent, foreignIdentifier));
        assertEquals(Errors.INVALID_REQUEST, identifierEvent.error);

        RecordingEvent redirectEvent = new RecordingEvent();
        MultivaluedMap<String, String> foreignRedirect = codeExchange();
        foreignRedirect.putSingle("app_redirect_uri", "https://evil.example.org/cb");
        assertThrows(RuntimeException.class, () -> trustingProvider(null, config).exchangeExternalImpl(redirectEvent, foreignRedirect));
        assertEquals(Errors.INVALID_REQUEST, redirectEvent.error);
    }

    @Test
    void authorizationCodeExchange_recordsInvalidTokenFromApple() throws Exception {
        config.setClientSecret(newSigningKey());
        config.setAllowedAppRedirectUris("https://app.example.com/cb");
        AppleIdentityProvider rejecting = new AppleIdentityProvider(null, config) {
            @Override
            public BrokeredIdentityContext sendTokenRequest(String code, String clientId, String userJson, AuthenticationSessionModel authSession, String redirectUri) {
                throw new IdentityBrokerException("token signature validation failed");
            }
        };
        MultivaluedMap<String, String> params = codeExchange();
        params.putSingle("app_redirect_uri", "https://app.example.com/cb");
        RecordingEvent event = new RecordingEvent();

        assertThrows(RuntimeException.class, () -> rejecting.exchangeExternalImpl(event, params));

        assertEquals(Errors.INVALID_TOKEN, event.error);
    }

    @Test
    void generateTokenRequest_signsShortLivedClientSecret() throws Exception {
        config.setTeamId("TEAM123456");
        config.setKeyId("KEY1234567");
        config.setClientSecret(newSigningKey());

        String secret = trustingProvider(httpSession(), config)
                .generateTokenRequest("code", "com.example.web", "https://id.example.com/cb")
                .getParam("client_secret");

        JsonWebToken token = new JWSInput(secret).readJsonContent(JsonWebToken.class);
        assertEquals("com.example.web", token.getSubject());
        assertEquals("TEAM123456", token.getIssuer());
        long lifespan = token.getExp() - Time.currentTime();
        assertTrue(lifespan > 300 && lifespan <= 3600, "lifespan was " + lifespan);
    }

    private static String newSigningKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
    }

    private static MultivaluedMap<String, String> idTokenExchange(String token) {
        MultivaluedMap<String, String> params = new MultivaluedHashMap<>();
        params.putSingle(OAuth2Constants.SUBJECT_TOKEN, token);
        params.putSingle(OAuth2Constants.SUBJECT_TOKEN_TYPE, OAuth2Constants.ID_TOKEN_TYPE);
        return params;
    }

    private static MultivaluedMap<String, String> codeExchange() {
        MultivaluedMap<String, String> params = new MultivaluedHashMap<>();
        params.putSingle(OAuth2Constants.SUBJECT_TOKEN, "code");
        return params;
    }

    private static KeycloakSession httpSession() {
        HttpClientProvider http = stub(HttpClientProvider.class, Map.of("getMaxConsumedResponseSize", 1024L));
        return stub(KeycloakSession.class, Map.of("getProvider", http));
    }

    private static final class RecordingEvent extends EventBuilder {

        private String error;

        private RecordingEvent() {
            super(stub(RealmModel.class, Map.of("isEventsEnabled", false, "getEventsListenersStream", Stream.empty())),
                    stub(KeycloakSession.class, Map.of("getKeycloakSessionFactory",
                            stub(KeycloakSessionFactory.class, Map.of("getProviderFactoriesStream", Stream.empty())))));
        }

        @Override
        public void error(String error) {
            this.error = error;
        }
    }
}
