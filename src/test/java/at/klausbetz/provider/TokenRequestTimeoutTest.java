package at.klausbetz.provider;

import jakarta.ws.rs.ext.RuntimeDelegate;
import org.apache.http.HttpHost;
import org.apache.http.HttpRequest;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.Configurable;
import org.apache.http.conn.ClientConnectionManager;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.params.HttpParams;
import org.apache.http.protocol.HttpContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.keycloak.connections.httpclient.HttpClientProvider;
import org.keycloak.models.KeycloakSession;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static at.klausbetz.provider.Stubs.stub;
import static org.junit.jupiter.api.Assertions.assertEquals;

class TokenRequestTimeoutTest {

    @BeforeAll
    static void installJaxRsRuntimeDelegate() {
        RuntimeDelegate.setInstance(new StubRuntimeDelegate());
    }

    @Test
    void generateTokenRequest_boundsEveryWait() throws Exception {
        AtomicReference<RequestConfig> sent = new AtomicReference<>();
        CloseableHttpClient client = new CloseableHttpClient() {
            @Override
            protected CloseableHttpResponse doExecute(HttpHost target, HttpRequest request, HttpContext context) {
                sent.set(((Configurable) request).getConfig());
                return null;
            }

            @Override
            public void close() {
            }

            @Override
            @Deprecated
            public HttpParams getParams() {
                throw new UnsupportedOperationException();
            }

            @Override
            @Deprecated
            public ClientConnectionManager getConnectionManager() {
                throw new UnsupportedOperationException();
            }
        };
        HttpClientProvider http = stub(HttpClientProvider.class, Map.of("getHttpClient", client, "getMaxConsumedResponseSize", 1024L));
        AppleIdentityProvider online = new AppleIdentityProvider(stub(KeycloakSession.class, Map.of("getProvider", http)), new AppleIdentityProviderConfig()) {
            @Override
            public void prepareClientSecret(String clientId) {
            }
        };

        online.generateTokenRequest("code", "com.example.web", "https://id.example.com/cb").asResponse();

        assertEquals(5000, sent.get().getConnectTimeout());
        assertEquals(10000, sent.get().getSocketTimeout());
        assertEquals(5000, sent.get().getConnectionRequestTimeout());
    }
}
