# Running Keycloak and Apple Identity Provider in a container

The following `Dockerfile` creates a pre-configured Keycloak image that enables the health and metrics endpoints, 
enables the token exchange feature and the Fine-Grained Admin Permissions, uses a PostgreSQL database and installs Apple Identity Provider extension:

```Dockerfile
FROM quay.io/keycloak/keycloak:26.8.3 AS builder

ENV KC_HEALTH_ENABLED=true
ENV KC_FEATURES=token-exchange,admin-fine-grained-authz
ENV KC_DB=postgres
ENV KC_HTTP_RELATIVE_PATH="/auth"

COPY --from=ghcr.io/bl4ko/keycloak-apple-idp:1.18.0 /apple-identity-provider.jar /opt/keycloak/providers/

# build optimized image
RUN /opt/keycloak/bin/kc.sh build 

FROM quay.io/keycloak/keycloak:26.8.3

COPY --from=builder /opt/keycloak/ /opt/keycloak/
WORKDIR /opt/keycloak

ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
```

Then, run:

```shell
docker build -t my-keycloak:latest .
```

References:

- https://www.keycloak.org/server/containers
