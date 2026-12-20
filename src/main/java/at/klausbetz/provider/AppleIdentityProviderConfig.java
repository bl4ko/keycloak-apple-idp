package at.klausbetz.provider;

import org.keycloak.broker.oidc.OIDCIdentityProviderConfig;
import org.keycloak.models.IdentityProviderModel;

import java.util.LinkedHashSet;
import java.util.Set;

public class AppleIdentityProviderConfig extends OIDCIdentityProviderConfig {

    private static final String TEAM_ID = "teamId";
    private static final String KEY_ID = "keyId";
    private static final String TOKEN_EXCHANGE_ACCOUNT_LINKING_ENABLED = "tokenExchangeAccountLinkingEnabled";
    private static final String ALLOWED_APP_IDENTIFIERS = "allowedAppIdentifiers";
    private static final String ALLOWED_APP_REDIRECT_URIS = "allowedAppRedirectUris";
    private static final String DISPLAY_ICON_CLASSES = "fa fa-apple";
    private static final String DISPLAY_NAME = "displayName";
    private static final String DEFAULT_DISPLAY_NAME = "Sign in with Apple";

    public AppleIdentityProviderConfig(IdentityProviderModel identityProviderModel) {
        super(identityProviderModel);
    }

    public AppleIdentityProviderConfig() {
    }

    public String getTeamId() {
        return getConfig().get(TEAM_ID);
    }

    public void setTeamId(String teamId) {
        getConfig().put(TEAM_ID, teamId);
    }

    public String getKeyId() {
        return getConfig().get(KEY_ID);
    }

    public void setKeyId(String keyId) {
        getConfig().put(KEY_ID, keyId);
    }

    public boolean isTokenExchangeAccountLinkingEnabled() {
        return Boolean.parseBoolean(getConfig().get(TOKEN_EXCHANGE_ACCOUNT_LINKING_ENABLED));
    }

    public void setTokenExchangeAccountLinkingEnabled(boolean tokenExchangeAccountLinkingEnabled) {
        getConfig().put(TOKEN_EXCHANGE_ACCOUNT_LINKING_ENABLED, Boolean.toString(tokenExchangeAccountLinkingEnabled));
    }

    public Set<String> getAllowedAppIdentifiers() {
        Set<String> allowed = new LinkedHashSet<>();
        if (getClientId() != null && !getClientId().isBlank()) {
            allowed.add(getClientId().trim());
        }
        addCsvValues(allowed, getConfig().get(ALLOWED_APP_IDENTIFIERS));
        return allowed;
    }

    public void setAllowedAppIdentifiers(String allowedAppIdentifiers) {
        getConfig().put(ALLOWED_APP_IDENTIFIERS, allowedAppIdentifiers);
    }

    public Set<String> getAllowedAppRedirectUris() {
        Set<String> allowed = new LinkedHashSet<>();
        addCsvValues(allowed, getConfig().get(ALLOWED_APP_REDIRECT_URIS));
        return allowed;
    }

    public void setAllowedAppRedirectUris(String allowedAppRedirectUris) {
        getConfig().put(ALLOWED_APP_REDIRECT_URIS, allowedAppRedirectUris);
    }

    private static void addCsvValues(Set<String> target, String raw) {
        if (raw == null || raw.isBlank()) {
            return;
        }
        for (String item : raw.split(",")) {
            if (!item.isBlank()) {
                target.add(item.trim());
            }
        }
    }

    @Override
    public void setDisplayName(String displayName) {
        getConfig().put(DISPLAY_NAME, displayName);
    }

    @Override
    public String getDisplayName() {
        var displayName = getConfig().get(DISPLAY_NAME);
        if (displayName == null || displayName.isBlank()) {
            return DEFAULT_DISPLAY_NAME;
        }
        return displayName;
    }

    @Override
    public boolean isDisableUserInfoService() {
        return true;
    }

    @Override
    public String getDisplayIconClasses() {
        return DISPLAY_ICON_CLASSES;
    }
}