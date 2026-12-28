package at.klausbetz.provider;

import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.ext.RuntimeDelegate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.keycloak.OAuth2Constants;
import org.keycloak.broker.oidc.mappers.AbstractClaimMapper;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.broker.provider.IdentityBrokerException;
import org.keycloak.events.EventBuilder;
import org.keycloak.models.IdentityProviderMapperModel;
import org.keycloak.models.IdentityProviderSyncMode;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.sessions.AuthenticationSessionModel;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static at.klausbetz.provider.AppleTokenFixture.idToken;
import static at.klausbetz.provider.AppleTokenFixture.tokenResponse;
import static at.klausbetz.provider.AppleTokenFixture.trustingProvider;
import static at.klausbetz.provider.Stubs.stub;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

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

    @ParameterizedTest
    @ValueSource(strings = {"false", "\"false\""})
    void mappersCannotReadUnverifiedEmail(String verified) throws Exception {
        String claims = "\"email\":\"jane@example.com\",\"email_verified\":" + verified;

        for (BrokeredIdentityContext identity : List.of(identity(claims), exchangedIdentity(claims))) {
            assertEquals(Map.of(), sessionNotes(identity));
            assertNull(identity.getEmail());
            assertNull(AbstractClaimMapper.getClaimValue(identity, "email"));
            assertEquals("false", AbstractClaimMapper.getClaimValue(identity, "email_verified").toString());
        }
    }

    @Test
    void mappersReadVerifiedEmail() throws Exception {
        String claims = "\"email\":\"jane@example.com\",\"email_verified\":true";

        for (BrokeredIdentityContext identity : List.of(identity(claims), exchangedIdentity(claims))) {
            assertEquals("jane@example.com", identity.getEmail());
            assertEquals(Map.of("email", "jane@example.com"), sessionNotes(identity));
        }
    }

    @Test
    void jsonMapperReadsNameButNotEmailOfUserForm() throws Exception {
        BrokeredIdentityContext identity = provider.getFederatedIdentity(
                "{\"name\":{\"firstName\":\"Jane\"},\"email\":\"jane@example.com\"}", tokenResponse("\"email_verified\":false"));
        for (String field : List.of("name.firstName", "email")) {
            new AppleJsonUserAttributeMapper().preprocessFederatedIdentity(null, null,
                    mapper(Map.of("jsonField", field, "userAttribute", field)), identity);
        }

        assertEquals("Jane", identity.getUserAttribute("name.firstName"));
        assertNull(identity.getUserAttribute("email"));
    }

    @Test
    void claimFilterTreatsUnverifiedEmailAsMissing() throws Exception {
        config.setFilteredByClaims(true);
        config.setClaimFilterName("email");
        config.setClaimFilterValue(".*@example\\.com");

        assertEquals("jane@example.com", identity("\"email\":\"jane@example.com\",\"email_verified\":true").getEmail());
        assertThrows(IdentityBrokerException.class, () -> identity("\"email\":\"jane@example.com\",\"email_verified\":false"));
    }

    @Test
    void usernameTemplateNeverYieldsEmptyBrokerId() throws Exception {
        IdentityProviderMapperModel template = mapper(Map.of("template", "${CLAIM.email}", "target", "BROKER_ID"));

        BrokeredIdentityContext verified = identity("\"email\":\"jane@example.com\",\"email_verified\":true");
        new AppleUsernameTemplateMapper().preprocessFederatedIdentity(null, null, template, verified);
        assertEquals("jane@example.com", verified.getId());

        BrokeredIdentityContext unverified = identity("\"email\":\"jane@example.com\",\"email_verified\":false");
        assertThrows(IdentityBrokerException.class,
                () -> new AppleUsernameTemplateMapper().preprocessFederatedIdentity(null, null, template, unverified));
    }

    private BrokeredIdentityContext exchangedIdentity(String claims) {
        RealmModel realm = stub(RealmModel.class, Map.of("isEventsEnabled", false, "getEventsListenersStream", Stream.empty()));
        KeycloakSessionFactory factory = stub(KeycloakSessionFactory.class, Map.of("getProviderFactoriesStream", Stream.empty()));
        EventBuilder event = new EventBuilder(realm, stub(KeycloakSession.class, Map.of("getKeycloakSessionFactory", factory)));
        MultivaluedMap<String, String> params = new MultivaluedHashMap<>();
        params.putSingle(OAuth2Constants.SUBJECT_TOKEN, idToken(claims));
        params.putSingle(OAuth2Constants.SUBJECT_TOKEN_TYPE, OAuth2Constants.ID_TOKEN_TYPE);
        return provider.exchangeExternalImpl(event, params);
    }

    private static Map<String, String> sessionNotes(BrokeredIdentityContext identity) {
        IdentityProviderMapperModel model = mapper(Map.of(
                "claims", "[{\"key\":\"email\",\"value\":\".*\"}]", "are.claim.values.regex", "true"));
        new AppleUserSessionNoteMapper().importNewUser(null, null, null, model, identity);
        Map<String, String> notes = new HashMap<>();
        UserSessionModel userSession = (UserSessionModel) Proxy.newProxyInstance(UserSessionModel.class.getClassLoader(),
                new Class<?>[] {UserSessionModel.class}, (proxy, method, args) -> notes.put((String) args[0], (String) args[1]));
        identity.addSessionNotesToUserSession(userSession);
        return notes;
    }

    private static IdentityProviderMapperModel mapper(Map<String, String> config) {
        IdentityProviderMapperModel model = new IdentityProviderMapperModel();
        model.setConfig(new HashMap<>(config));
        return model;
    }

    private BrokeredIdentityContext identity(String claims) throws Exception {
        return provider.getFederatedIdentity(null, tokenResponse(claims));
    }
}
