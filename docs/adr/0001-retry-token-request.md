# 1. Retry the Apple token request on transient connection failures

## Status

Accepted

## Context

Apple's token endpoint is reached through Keycloak's pooled HTTP client. A pooled connection that Apple has already closed fails with `NoHttpResponseException` on the next request, which broke otherwise valid logins (upstream issue #116, klausbetz/apple-identity-provider-keycloak).

## Decision

`AppleIdentityProvider.sendTokenRequest` wraps the token request in `Retry.withRetry(..., 3)`, so a stale pooled connection is replaced and the request is repeated up to three times. Timeouts (`InterruptedIOException`: connection pool, connect, and read), `SSLException`, and `UnknownHostException` are not retried, because each attempt would hold the request thread for the full timeout again.

## Consequences

A transient connection failure no longer fails the login. An Apple endpoint that refuses connections takes up to three attempts before the error is returned; one that does not answer fails after the first timeout.
