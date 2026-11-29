# 1. Retry the Apple token request on transient connection failures

## Status

Accepted

## Context

Apple's token endpoint is reached through Keycloak's pooled HTTP client. A pooled connection that Apple has already closed fails with `NoHttpResponseException` on the next request, which broke otherwise valid logins (upstream issue #116, klausbetz/apple-identity-provider-keycloak).

## Decision

`AppleIdentityProvider.sendTokenRequest` wraps the token request in `Retry.withRetry(..., 3)`, so a stale pooled connection is replaced and the request is repeated up to three times.

## Consequences

A transient connection failure no longer fails the login. A permanently unreachable Apple endpoint takes up to three attempts before the error is returned.
