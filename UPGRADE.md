# Upgrading Apple Identity Provider for Keycloak

Since breaking changes not only occur within Keycloak, but also in this extension, it is necessary to migrate data in rare cases after an extension upgrade.

### Upgrade from 1.18.3 or earlier
- With "Trust Email" on, an email counts only if the `email_verified` claim of the ID token is true. Otherwise the provider ignores the email and uses the Apple user ID (`sub`) as the username. A new user with an unverified email gets an account without email and is asked to complete the profile if the realm requires an email. Users who are already linked still log in and keep their stored email.
- Mappers and the "filtered by claim" restriction treat an unverified email as missing. A filter on `email` therefore rejects these logins, also for users who are already linked.
- A username template with target `BROKER_ID` rejects the login if one of its claims is missing.

### Upgrade from 1.18.2 or earlier
- The "filtered by claim" restriction of the identity provider now also applies to token exchange with an Apple ID token. Requests that do not match the filter are rejected with `invalid_token`. Before, only logins and `authorization_code` exchanges applied it.

### Upgrade from <1.18.0 to 1.18.0 or later
- Token exchange accepts an ID token only if its `aud` is the Client ID or is listed in "Allowed App Identifiers". Add the Bundle IDs of your native apps there. The same list applies to `app_identifier`.
- Add every `app_redirect_uri` that your apps send to "Allowed App Redirect URIs".

### Upgrade from <1.14.0 to 1.14.0 or later
- The field p8-Key got dropped in favor of the field Client-Secret in the Admin-UI in version 1.14.0. Please paste the p8-Key into Client-Secret instead. Otherwise you will get the error `"invalid_client"` from Apple and login does not work.
