FROM --platform=$BUILDPLATFORM gradle:9.9.4-jdk17@sha256:b1519855caf683f916cbcc89eabf01fd83ee711ab8a7dcbfd0104ffb605f9436 AS builder
WORKDIR /src
COPY *.gradle gradle.properties* ./
COPY src/main src/main
RUN gradle jar --no-daemon && install -m 0444 build/libs/*.jar /apple-identity-provider.jar

FROM busybox:1.38@sha256:850f8d5ddea5167d5818f023fbbf809d9dcffc9d3c844e597e26b27b401ab7d5
COPY --from=builder /apple-identity-provider.jar /apple-identity-provider.jar
USER 65532:65532
