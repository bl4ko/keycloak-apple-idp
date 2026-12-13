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

import java.util.concurrent.CompletionStage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
