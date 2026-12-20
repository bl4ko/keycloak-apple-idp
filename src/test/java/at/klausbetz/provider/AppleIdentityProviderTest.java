package at.klausbetz.provider;

import jakarta.ws.rs.SeBootstrap;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.EntityPart;
import jakarta.ws.rs.core.Link;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriBuilder;
import jakarta.ws.rs.core.Variant;
import jakarta.ws.rs.ext.RuntimeDelegate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.broker.provider.IdentityBrokerException;
import org.keycloak.representations.JsonWebToken;

import java.util.Set;
import java.util.concurrent.CompletionStage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppleIdentityProviderTest {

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
        provider = new AppleIdentityProvider(null, config);
    }

    @Test
    void handleUserJson_setsFirstAndLastNameFromValidJson() {
        BrokeredIdentityContext context = new BrokeredIdentityContext("user-1", config);
        String userJson = "{\"name\":{\"firstName\":\"Jane\",\"lastName\":\"Doe\"},\"email\":\"jane@example.com\"}";

        BrokeredIdentityContext result = provider.handleUserJson(context, userJson);

        assertSame(context, result);
        assertEquals("Jane", result.getFirstName());
        assertEquals("Doe", result.getLastName());
    }

    @Test
    void handleUserJson_preservesExistingNonBlankNamesAndFillsBlankNames() {
        BrokeredIdentityContext context = new BrokeredIdentityContext("user-1", config);
        context.setFirstName("Existing");
        context.setLastName("   ");
        String userJson = "{\"name\":{\"firstName\":\"Jane\",\"lastName\":\"Doe\"}}";

        BrokeredIdentityContext result = provider.handleUserJson(context, userJson);

        assertEquals("Existing", result.getFirstName());
        assertEquals("Doe", result.getLastName());
    }

    @Test
    void handleUserJson_ignoresMalformedJsonAndLeavesContextUnchanged() {
        BrokeredIdentityContext context = new BrokeredIdentityContext("user-1", config);
        context.setFirstName("Existing");

        BrokeredIdentityContext result = provider.handleUserJson(context, "{\"name\":{\"firstName\":\"SecretFirst\"");

        assertSame(context, result);
        assertEquals("Existing", result.getFirstName());
        assertNull(result.getLastName());
    }

    @Test
    void handleUserJson_propagatesUnexpectedRuntimeException() {
        BrokeredIdentityContext failingContext = new BrokeredIdentityContext("user-1", config) {
            @Override
            public void setFirstName(String firstName) {
                throw new IllegalStateException("unexpected failure");
            }
        };
        String userJson = "{\"name\":{\"firstName\":\"Jane\",\"lastName\":\"Doe\"}}";

        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> provider.handleUserJson(failingContext, userJson));

        assertEquals("unexpected failure", thrown.getMessage());
    }

    @Test
    void validateTokenAudience_acceptsClientIdAndAllowedAppsAndRejectsForeignAudience() {
        config.setClientId("com.example.web");
        config.setAllowedAppIdentifiers("com.example.ios, com.example.macos ");

        JsonWebToken webToken = new JsonWebToken();
        webToken.audience("com.example.web");
        assertSame(webToken, provider.validateTokenAudience(webToken));

        JsonWebToken iosToken = new JsonWebToken();
        iosToken.audience("com.example.ios");
        assertSame(iosToken, provider.validateTokenAudience(iosToken));

        JsonWebToken foreignToken = new JsonWebToken();
        foreignToken.audience("com.evil.other");
        assertThrows(IdentityBrokerException.class, () -> provider.validateTokenAudience(foreignToken));
        assertThrows(IdentityBrokerException.class, () -> provider.validateTokenAudience(null));
    }

    @Test
    void isEmailVerified_handlesBooleanAndStringClaims() {
        JsonWebToken boolTrue = new JsonWebToken();
        boolTrue.setOtherClaims("email_verified", Boolean.TRUE);
        assertTrue(AppleIdentityProvider.isEmailVerified(boolTrue));

        JsonWebToken strTrue = new JsonWebToken();
        strTrue.setOtherClaims("email_verified", "true");
        assertTrue(AppleIdentityProvider.isEmailVerified(strTrue));

        JsonWebToken strFalse = new JsonWebToken();
        strFalse.setOtherClaims("email_verified", "false");
        assertFalse(AppleIdentityProvider.isEmailVerified(strFalse));

        assertFalse(AppleIdentityProvider.isEmailVerified(new JsonWebToken()));
        assertFalse(AppleIdentityProvider.isEmailVerified(null));
    }

    @Test
    void parseUser_stripsArbitraryClaimsAndIgnoresNullNodes() throws Exception {
        AppleUserRepresentation parsed = provider.parseUser(
                "{\"name\":{\"firstName\":\"Jane\",\"lastName\":null},\"roles\":[\"admin\"],\"email\":\"forged@example.com\"}");

        assertEquals("Jane", parsed.getFirstName());
        assertNull(parsed.getLastName());
        assertNotNull(parsed.getProfile());
        assertNull(parsed.getProfile().get("roles"));
        assertNull(parsed.getProfile().get("email"));
        assertEquals("Jane", parsed.getProfile().get("name").get("firstName").asText());
        assertNull(parsed.getProfile().get("name").get("lastName"));

        AppleUserRepresentation empty = provider.parseUser("");
        assertNull(empty.getFirstName());
        assertNull(empty.getProfile());
    }

    @Test
    void config_parsesAllowedAppIdentifiersAndRedirectUris() {
        config.setClientId("com.example.web");
        config.setAllowedAppIdentifiers(" com.example.ios , , com.example.tv ");
        config.setAllowedAppRedirectUris("https://app.example.com/cb, https://ios.example.com/cb");

        assertEquals(Set.of("com.example.web", "com.example.ios", "com.example.tv"), config.getAllowedAppIdentifiers());
        assertEquals(Set.of("https://app.example.com/cb", "https://ios.example.com/cb"), config.getAllowedAppRedirectUris());
    }

    @Test
    void sanitizeForLog_stripsControlCharactersAndTruncates() {
        assertEquals("a_b_c", AppleIdentityProvider.sanitizeForLog("a\rb\nc", 64));
        assertEquals("12345...(truncated)", AppleIdentityProvider.sanitizeForLog("1234567890", 5));
        assertEquals("<null>", AppleIdentityProvider.sanitizeForLog(null, 10));
    }

    private static final class StubRuntimeDelegate extends RuntimeDelegate {

        @Override
        @SuppressWarnings("unchecked")
        public <T> HeaderDelegate<T> createHeaderDelegate(Class<T> type) {
            if (MediaType.class.equals(type)) {
                return (HeaderDelegate<T>) new HeaderDelegate<MediaType>() {
                    @Override
                    public MediaType fromString(String value) {
                        String[] parts = value.split("/", 2);
                        return new MediaType(parts[0], parts.length > 1 ? parts[1] : MediaType.MEDIA_TYPE_WILDCARD);
                    }

                    @Override
                    public String toString(MediaType value) {
                        return value.getType() + "/" + value.getSubtype();
                    }
                };
            }
            throw new UnsupportedOperationException();
        }

        @Override
        public UriBuilder createUriBuilder() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Response.ResponseBuilder createResponseBuilder() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Variant.VariantListBuilder createVariantListBuilder() {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> T createEndpoint(Application application, Class<T> endpointType) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Link.Builder createLinkBuilder() {
            throw new UnsupportedOperationException();
        }

        @Override
        public SeBootstrap.Configuration.Builder createConfigurationBuilder() {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<SeBootstrap.Instance> bootstrap(Application application, SeBootstrap.Configuration configuration) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<SeBootstrap.Instance> bootstrap(Class<? extends Application> clazz, SeBootstrap.Configuration configuration) {
            throw new UnsupportedOperationException();
        }

        @Override
        public EntityPart.Builder createEntityPartBuilder(String partName) {
            throw new UnsupportedOperationException();
        }
    }
}
