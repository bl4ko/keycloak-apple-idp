package at.klausbetz.provider;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import org.jboss.logging.Logger;
import org.keycloak.OAuth2Constants;
import org.keycloak.OAuthErrorException;
import org.keycloak.broker.oidc.OIDCIdentityProvider;
import org.keycloak.broker.oidc.OIDCIdentityProviderConfig;
import org.keycloak.broker.oidc.mappers.AbstractJsonUserAttributeMapper;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.broker.provider.IdentityBrokerException;
import org.keycloak.broker.provider.util.SimpleHttp;
import org.keycloak.broker.social.SocialIdentityProvider;
import org.keycloak.common.util.Base64;
import org.keycloak.common.util.Time;
import org.keycloak.crypto.KeyWrapper;
import org.keycloak.crypto.ServerECDSASignatureSignerContext;
import org.keycloak.events.Details;
import org.keycloak.events.Errors;
import org.keycloak.events.EventBuilder;
import org.keycloak.http.simple.SimpleHttpRequest;
import org.keycloak.jose.jws.JWSBuilder;
import org.keycloak.jose.jws.JWSInput;
import org.keycloak.jose.jws.JWSInputException;
import org.keycloak.models.*;
import org.keycloak.protocol.oidc.OIDCLoginProtocol;
import org.keycloak.representations.AccessTokenResponse;
import org.keycloak.representations.JsonWebToken;
import org.keycloak.services.ErrorResponseException;
import org.keycloak.services.Urls;
import org.keycloak.sessions.AuthenticationSessionModel;
import org.keycloak.vault.VaultStringSecret;

import java.io.IOException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Set;

public class AppleIdentityProvider extends OIDCIdentityProvider implements SocialIdentityProvider<OIDCIdentityProviderConfig> {

    public static final String OAUTH2_PARAMETER_CODE = "code";

    private static final Logger logger = Logger.getLogger(AppleIdentityProvider.class);
    private static final String AUTH_URL = "https://appleid.apple.com/auth/authorize?response_mode=form_post";
    private static final String TOKEN_URL = "https://appleid.apple.com/auth/token";
    private static final String JWKS_URL = "https://appleid.apple.com/auth/keys";
    private static final String ISSUER = "https://appleid.apple.com";
    private static final int CLIENT_SECRET_LIFESPAN_SECONDS = 3600;
    private static final int MAX_USER_JSON_LENGTH = 8192;
    private static final int CONNECTION_REQUEST_TIMEOUT_MILLIS = 5000;
    private static final int CONNECT_TIMEOUT_MILLIS = 5000;
    private static final int SOCKET_TIMEOUT_MILLIS = 10000;
    static final String APPLE_AUTHZ_CODE = "apple-authz-code";

    private String preparedClientSecret;

    public AppleIdentityProvider(KeycloakSession session, AppleIdentityProviderConfig config) {
        super(session, config);

        config.setAuthorizationUrl(AUTH_URL);
        config.setTokenUrl(TOKEN_URL);
        config.setJwksUrl(JWKS_URL);
        config.setValidateSignature(true);
        config.setUseJwksUrl(true);
        config.setClientAuthMethod(OIDCLoginProtocol.CLIENT_SECRET_POST);
        config.setIssuer(ISSUER);
    }

    @Override
    public Object callback(RealmModel realm, AuthenticationCallback callback, EventBuilder event) {
        return new AppleIdentityProviderEndpoint(this, realm, callback, event, session);
    }

    @Override
    protected String getDefaultScopes() {
        return "name%20email";
    }

    @Override
    public AppleIdentityProviderConfig getConfig() {
        return (AppleIdentityProviderConfig) super.getConfig();
    }

    @Override
    protected BrokeredIdentityContext exchangeExternalImpl(EventBuilder event, MultivaluedMap<String, String> params) {
        TokenExchangeParams exchangeParams = new TokenExchangeParams(params);
        if (exchangeParams.getSubjectToken() == null || exchangeParams.getSubjectToken().isBlank()) {
            event.detail(Details.REASON, OAuth2Constants.SUBJECT_TOKEN + " param unset");
            event.error(Errors.INVALID_TOKEN);
            throw new ErrorResponseException(OAuthErrorException.INVALID_TOKEN, "token not set", Response.Status.BAD_REQUEST);
        }

        BrokeredIdentityContext context;
        if (OAuth2Constants.ID_TOKEN_TYPE.equals(exchangeParams.getSubjectTokenType())) {
            context = validateAppleIdToken(event, exchangeParams.getSubjectToken());
            if (exchangeParams.getUserJson() != null) {
                context = handleUserJson(context, exchangeParams.getUserJson());
            }
        } else if (APPLE_AUTHZ_CODE.equals(exchangeParams.getSubjectTokenType())) {
            context = exchangeAuthorizationCode(event, exchangeParams.getSubjectToken(), exchangeParams.getUserJson(), exchangeParams.getAppIdentifier(), exchangeParams.getAppRedirectUri());
        } else {
            event.detail(Details.REASON, OAuth2Constants.SUBJECT_TOKEN_TYPE + " invalid");
            event.error(Errors.INVALID_TOKEN_TYPE);
            throw new ErrorResponseException(OAuthErrorException.INVALID_TOKEN, "invalid token type", Response.Status.BAD_REQUEST);
        }

        if (context != null && getConfig().isTokenExchangeAccountLinkingEnabled()) {
            autoLinkIfPossible(context);
        }
        return context;
    }

    private void autoLinkIfPossible(BrokeredIdentityContext context) {
        if (!getConfig().isTrustEmail()) {
            return;
        }
        Object validated = context.getContextData().get(VALIDATED_ID_TOKEN);
        if (!(validated instanceof JsonWebToken idToken) || !isEmailVerified(idToken)) {
            return;
        }

        RealmModel realm = this.session.getContext().getRealm();
        String email = context.getEmail();
        if (email == null || email.isBlank()) {
            return;
        }

        UserModel existing = this.session.users().getUserByEmail(realm, email);
        if (existing == null || !existing.isEnabled() || !existing.isEmailVerified()) {
            return;
        }

        String providerAlias = getConfig().getAlias();

        FederatedIdentityModel existingLink = this.session.users().getFederatedIdentity(realm, existing, providerAlias);
        if (existingLink != null) {
            return;
        }

        FederatedIdentityModel newLink = new FederatedIdentityModel(providerAlias, context.getId(), context.getUsername());
        if (this.session.users().getUserByFederatedIdentity(realm, newLink) != null) {
            return;
        }
        this.session.users().addFederatedIdentity(realm, existing, newLink);
    }

    @Override
    protected BrokeredIdentityContext extractIdentity(AccessTokenResponse tokenResponse, String accessToken, JsonWebToken idToken) throws IOException {
        BrokeredIdentityContext identity = super.extractIdentity(tokenResponse, accessToken, idToken);
        if (Boolean.TRUE.equals(getConfig().isTrustEmail()) && identity.getEmail() != null && !isEmailVerified(idToken)) {
            identity.setEmail(null);
            identity.setUsername(idToken.getSubject());
        }
        return identity;
    }

    static boolean isEmailVerified(JsonWebToken idToken) {
        if (idToken == null || idToken.getOtherClaims() == null) {
            return false;
        }
        Object claim = idToken.getOtherClaims().get("email_verified");
        return Boolean.TRUE.equals(claim) || "true".equalsIgnoreCase(String.valueOf(claim));
    }

    private BrokeredIdentityContext validateAppleIdToken(EventBuilder event, String subjectToken) {
        event.detail("validation_method", "signature");
        if (getConfig().isUseJwksUrl()) {
            if (getConfig().getJwksUrl() == null) {
                event.detail(Details.REASON, "jwks url unset");
                event.error(Errors.INVALID_CONFIG);
                throw new ErrorResponseException(Errors.INVALID_CONFIG, "Invalid server config", Response.Status.BAD_REQUEST);
            }
        } else if (getConfig().getPublicKeySignatureVerifier() == null) {
            event.detail(Details.REASON, "public key unset");
            event.error(Errors.INVALID_CONFIG);
            throw new ErrorResponseException(Errors.INVALID_CONFIG, "Invalid server config", Response.Status.BAD_REQUEST);
        }

        JsonWebToken parsedToken;
        try {
            parsedToken = validateTokenAudience(validateToken(subjectToken, true));
            filterByClaims(parsedToken.getOtherClaims());
        } catch (IdentityBrokerException e) {
            logger.debug("Unable to validate token for exchange", e);
            event.detail(Details.REASON, "token validation failure");
            event.error(Errors.INVALID_TOKEN);
            throw new ErrorResponseException(OAuthErrorException.INVALID_TOKEN, "invalid token", Response.Status.BAD_REQUEST);
        }

        try {
            BrokeredIdentityContext context = extractIdentity(null, null, parsedToken);
            if (context == null) {
                event.detail(Details.REASON, "Failed to extract identity from token");
                event.error(Errors.INVALID_TOKEN);
                throw new ErrorResponseException(OAuthErrorException.INVALID_TOKEN, "invalid token", Response.Status.BAD_REQUEST);
            }

            context.getContextData().put(VALIDATED_ID_TOKEN, parsedToken);
            context.getContextData().put(EXCHANGE_PROVIDER, getConfig().getAlias());
            context.setIdp(this);
            return context;
        } catch (IOException e) {
            logger.debug("Unable to extract identity from identity token", e);
            event.detail(Details.REASON, "Unable to extract identity from identity token: " + e.getMessage());
            event.error(Errors.INVALID_TOKEN);
            throw new ErrorResponseException(OAuthErrorException.INVALID_TOKEN, "invalid token", Response.Status.BAD_REQUEST);
        }
    }

    public void prepareClientSecret(String clientId) {
        if (isValidSecret(this.preparedClientSecret, clientId)) {
            return;
        }
        String resolved = resolveClientSecret(getConfig().getClientSecret());
        if (isValidSecret(resolved, clientId)) {
            this.preparedClientSecret = resolved;
            return;
        }
        String secret = generateJWS(
                resolved,
                getConfig().getKeyId(),
                getConfig().getTeamId(),
                clientId);
        if (secret == null) {
            throw new IdentityBrokerException("Unable to generate Apple client secret JWT — check teamId/keyId/p8 key configuration");
        }
        this.preparedClientSecret = secret;
    }

    private String resolveClientSecret(String configured) {
        if (configured == null || session == null || session.vault() == null) {
            return configured;
        }
        try (VaultStringSecret vaultSecret = session.vault().getStringSecret(configured)) {
            return vaultSecret.get().orElse(configured);
        }
    }

    public BrokeredIdentityContext sendTokenRequest(String authorizationCode, String clientId, String userDataJson, AuthenticationSessionModel authSession, String redirectUri) throws IOException {
        try (SimpleHttp.Response response = Retry.withRetry(() -> generateTokenRequest(authorizationCode, clientId, redirectUri).asResponse(), 3)) {
            if (response.getStatus() > 299) {
                logger.warn("Error response from apple: status=" + response.getStatus() + ", body=" + sanitizeForLog(response.asString(), 256) + " Please consult the docs at https://github.com/klausbetz/apple-identity-provider-keycloak for troubleshooting");
                return null;
            }

            BrokeredIdentityContext federatedIdentity = getFederatedIdentity(userDataJson, response.asString());
            federatedIdentity.setIdp(AppleIdentityProvider.this);
            federatedIdentity.setAuthenticationSession(authSession);
            return federatedIdentity;
        }
    }

    public BrokeredIdentityContext getFederatedIdentity(String userData, String response) throws JsonProcessingException {
        BrokeredIdentityContext user = AppleIdentityProvider.this.getFederatedIdentity(response);

        if (userData != null && !userData.isBlank() && !userData.equals("null")) {
            try {
                AppleUserRepresentation appleUser = parseUser(userData);
                fillMissingNames(user, appleUser);
                if (appleUser.getProfile() != null) {
                    AbstractJsonUserAttributeMapper.storeUserProfileForMapper(user, appleUser.getProfile(), getConfig().getAlias());
                }
            } catch (JsonProcessingException e) {
                logger.warnf(e, "Failed to parse Apple user JSON for provider %s", getConfig().getAlias());
            }
        }

        return user;
    }

    JsonWebToken validateTokenAudience(JsonWebToken token) {
        Set<String> allowed = getConfig().getAllowedAppIdentifiers();
        if (token == null || allowed.isEmpty() || allowed.stream().noneMatch(token::hasAudience)) {
            throw new IdentityBrokerException("Invalid token audience");
        }
        return token;
    }

    @Override
    public JsonWebToken validateToken(String encodedToken) {
        return validateTokenAudience(super.validateToken(encodedToken, true));
    }

    @Override
    public SimpleHttpRequest authenticateTokenRequest(final SimpleHttpRequest tokenRequest) {
        String clientId = getConfig().getClientId();
        prepareClientSecret(clientId);
        return tokenRequest
                .param(OAUTH2_PARAMETER_CLIENT_ID, clientId)
                .param(OAUTH2_PARAMETER_CLIENT_SECRET, this.preparedClientSecret);
    }

    public SimpleHttp generateTokenRequest(String authorizationCode, String clientId, String redirectUri) {
        prepareClientSecret(clientId);
        return SimpleHttp.doPost(getConfig().getTokenUrl(), session)
                         .connectionRequestTimeoutMillis(CONNECTION_REQUEST_TIMEOUT_MILLIS)
                         .connectTimeoutMillis(CONNECT_TIMEOUT_MILLIS)
                         .socketTimeOutMillis(SOCKET_TIMEOUT_MILLIS)
                         .param(OAUTH2_PARAMETER_CODE, authorizationCode)
                         .param(OAUTH2_PARAMETER_REDIRECT_URI, redirectUri)
                         .param(OAUTH2_PARAMETER_GRANT_TYPE, OAUTH2_GRANT_TYPE_AUTHORIZATION_CODE)
                         .param(OAUTH2_PARAMETER_CLIENT_ID, clientId)
                         .param(OAUTH2_PARAMETER_CLIENT_SECRET, this.preparedClientSecret);
    }

    private String generateJWS(String p8Content, String keyId, String teamId, String clientId) {
        if (p8Content == null || p8Content.isBlank()) {
            return null;
        }
        try {
            KeyFactory kf = KeyFactory.getInstance("EC");

            PKCS8EncodedKeySpec keySpecPKCS8 = new PKCS8EncodedKeySpec(Base64.decode(
                    p8Content
                            .replace("-----BEGIN PRIVATE KEY-----", "")
                            .replace("-----END PRIVATE KEY-----", "")
                            .replace("\\n", "")
                            .replaceAll("\\s+", "")
            ));
            PrivateKey privateKey = kf.generatePrivate(keySpecPKCS8);
            KeyWrapper keyWrapper = new KeyWrapper();
            keyWrapper.setAlgorithm("ES256");
            keyWrapper.setPrivateKey(privateKey);
            keyWrapper.setKid(keyId);

            return new JWSBuilder()
                    .jsonContent(generateClientToken(teamId, clientId))
                    .sign(new ServerECDSASignatureSignerContext(keyWrapper));
        } catch (Exception e) {
            logger.error("Unable to generate JWS", e);
        }
        return null;
    }

    private boolean isValidSecret(String clientSecret, String expectedClientId) {
        if (clientSecret != null && !clientSecret.isEmpty()) {
            try {
                JWSInput jws = new JWSInput(clientSecret);
                JsonWebToken token = jws.readJsonContent(JsonWebToken.class);
                if (token == null || token.getExp() == null || Time.currentTime() + 300 >= token.getExp()) {
                    return false;
                }
                if (expectedClientId != null && !expectedClientId.equals(token.getSubject())) {
                    return false;
                }
                String teamId = getConfig().getTeamId();
                if (teamId != null && !teamId.isBlank() && !teamId.equals(token.getIssuer())) {
                    return false;
                }
                return token.hasAudience(ISSUER);
            } catch (JWSInputException e) {
                logger.debug("Secret is not a valid JWS");
            }
        }
        return false;
    }

    private JsonWebToken generateClientToken(String teamId, String clientId) {
        JsonWebToken jwt = new JsonWebToken();
        jwt.issuer(teamId);
        jwt.subject(clientId);
        jwt.audience(ISSUER);
        jwt.iat((long) Time.currentTime());
        jwt.exp(jwt.getIat() + CLIENT_SECRET_LIFESPAN_SECONDS);
        return jwt;
    }

    private BrokeredIdentityContext exchangeAuthorizationCode(EventBuilder event, String authorizationCode, String userJson, String appIdentifier, String appRedirectUri) {
        String clientId = getConfig().getClientId();
        if (appIdentifier != null && !appIdentifier.isBlank()) {
            if (!getConfig().getAllowedAppIdentifiers().contains(appIdentifier)) {
                event.detail(Details.REASON, "app_identifier not allowed");
                event.error(Errors.INVALID_REQUEST);
                throw new ErrorResponseException(OAuthErrorException.INVALID_REQUEST, "invalid app_identifier", Response.Status.BAD_REQUEST);
            }
            clientId = appIdentifier;
        }
        String redirectUri;
        if (appRedirectUri != null) {
            if (!getConfig().getAllowedAppRedirectUris().contains(appRedirectUri)) {
                event.detail(Details.REASON, "app_redirect_uri not allowed");
                event.error(Errors.INVALID_REQUEST);
                throw new ErrorResponseException(OAuthErrorException.INVALID_REQUEST, "invalid app_redirect_uri", Response.Status.BAD_REQUEST);
            }
            redirectUri = appRedirectUri;
        } else {
            redirectUri = Urls.identityProviderAuthnResponse(session.getContext().getUri().getBaseUri(), getConfig().getAlias(), session.getContext().getRealm().getName()).toString();
        }
        prepareClientSecret(clientId);
        try {
            return sendTokenRequest(authorizationCode, clientId, userJson, null, redirectUri);
        } catch (IdentityBrokerException e) {
            logger.debug("Unable to validate token for exchange", e);
            event.detail(Details.REASON, "token validation failure");
            event.error(Errors.INVALID_TOKEN);
            throw new ErrorResponseException(OAuthErrorException.INVALID_TOKEN, "invalid token", Response.Status.BAD_REQUEST);
        } catch (IOException e) {
            logger.warn("Error exchanging apple authorization_code. clientId=" + sanitizeForLog(clientId, 128), e);
            return null;
        }
    }

    BrokeredIdentityContext handleUserJson(BrokeredIdentityContext context, String userJson) {
        try {
            fillMissingNames(context, parseUser(userJson));
        } catch (JsonProcessingException e) {
            logger.warnf(e, "Failed to parse Apple user JSON for provider %s", getConfig().getAlias());
        }
        return context;
    }

    private static void fillMissingNames(BrokeredIdentityContext context, AppleUserRepresentation appleUser) {
        if (appleUser.getFirstName() != null && (context.getFirstName() == null || context.getFirstName().isBlank())) {
            context.setFirstName(appleUser.getFirstName());
        }
        if (appleUser.getLastName() != null && (context.getLastName() == null || context.getLastName().isBlank())) {
            context.setLastName(appleUser.getLastName());
        }
    }

    AppleUserRepresentation parseUser(String userJson) throws JsonProcessingException {
        AppleUserRepresentation appleUser = new AppleUserRepresentation();
        if (userJson == null || userJson.isBlank() || userJson.equals("null") || userJson.length() > MAX_USER_JSON_LENGTH) {
            return appleUser;
        }
        JsonNode profile = mapper.readTree(userJson);
        if (profile == null || !profile.isObject()) {
            return appleUser;
        }
        JsonNode nameNode = profile.get("name");
        if (nameNode != null && nameNode.isObject()) {
            ObjectNode safeName = mapper.createObjectNode();
            JsonNode firstNameNode = nameNode.get("firstName");
            if (firstNameNode != null && firstNameNode.isTextual()) {
                String firstName = firstNameNode.asText();
                appleUser.setFirstName(firstName);
                safeName.put("firstName", firstName);
            }
            JsonNode lastNameNode = nameNode.get("lastName");
            if (lastNameNode != null && lastNameNode.isTextual()) {
                String lastName = lastNameNode.asText();
                appleUser.setLastName(lastName);
                safeName.put("lastName", lastName);
            }
            if (!safeName.isEmpty()) {
                ObjectNode safeProfile = mapper.createObjectNode();
                safeProfile.set("name", safeName);
                appleUser.setProfile(safeProfile);
            }
        }

        return appleUser;
    }

    static String sanitizeForLog(String value, int maxLen) {
        if (value == null) {
            return "<null>";
        }
        String cleaned = value.replaceAll("[\\r\\n\\p{Cntrl}]", "_");
        return cleaned.length() > maxLen ? cleaned.substring(0, maxLen) + "...(truncated)" : cleaned;
    }
}
