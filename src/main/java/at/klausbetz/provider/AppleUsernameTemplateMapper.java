package at.klausbetz.provider;

import org.keycloak.broker.oidc.mappers.UsernameTemplateMapper;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.broker.provider.IdentityBrokerException;
import org.keycloak.models.IdentityProviderMapperModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;

public class AppleUsernameTemplateMapper extends UsernameTemplateMapper {
    private static final String[] cp = new String[] {AppleIdentityProviderFactory.PROVIDER_ID};

    @Override
    public String[] getCompatibleProviders() {
        return cp;
    }

    @Override
    public String getId() {
        return "apple-username-template-mapper";
    }

    @Override
    public void preprocessFederatedIdentity(KeycloakSession session, RealmModel realm, IdentityProviderMapperModel mapperModel, BrokeredIdentityContext context) {
        super.preprocessFederatedIdentity(session, realm, mapperModel, context);
        if (context.getId() == null || context.getId().isBlank()) {
            throw new IdentityBrokerException("Username template produced an empty broker user ID");
        }
    }
}
