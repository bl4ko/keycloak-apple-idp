# 4. Limit the generated client secret to one hour

## Status

Accepted

## Context

The provider signs a new Apple client secret for each request that needs one and never stores it. The secret was valid for 180 days, close to Apple's limit of six months, so a copy leaked from a proxy or a log stayed usable long after the request.

## Decision

`AppleIdentityProvider.generateClientToken` sets `exp` to 3600 seconds after `iat`. This leaves room for the 300-second margin of ADR 0002 and for clock drift.

## Consequences

A leaked secret expires within one hour. Logins fail with `invalid_client` if the Keycloak clock is more than one hour behind Apple. A JWT that an administrator configures as the client secret keeps its own expiry.
