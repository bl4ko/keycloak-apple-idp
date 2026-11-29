# 3. Repeat authentication when a duplicate callback races first-broker-login

## Status

Accepted

## Context

A load balancer or proxy can deliver the Apple callback twice. Both deliveries run first-broker-login concurrently and the second federated-identity insert fails with `ModelDuplicateException` (upstream issue #117, klausbetz/apple-identity-provider-keycloak).

## Decision

`AppleIdentityProviderEndpoint` catches `ModelDuplicateException` from `callback.authenticated(federatedIdentity)`, logs a warning, and calls `callback.authenticated` once more. The federated link now exists, so the second pass logs the user in as an existing user.

## Consequences

Duplicate callback delivery no longer produces an error page. The retry is limited to one extra attempt; any other failure still propagates.
