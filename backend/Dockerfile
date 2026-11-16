FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk-alpine AS build

WORKDIR /app

COPY . /app

RUN chmod +x ./gradlew && ./gradlew clean bootJar -x spotlessCheck

FROM eclipse-temurin:25-jre-alpine AS image

WORKDIR /app

# OCI image description label
LABEL org.opencontainers.image.description="Partnerportaal application container image"

# The demo-profile reset endpoint (POST /api/demo/reset) re-runs valtimo-bootstrap/bootstrap.sh
# from inside this container (mounted read-only by docker-compose.yaml), so the image needs its
# interpreter and the tools the script itself shells out to.
#
# socat is for something else: entrypoint.sh uses it to make localhost:8081 — the URL the
# *browser* knows Keycloak by, and therefore the only URL this container may redeem tokens at
# without being told its tokens have the wrong issuer — resolve to Keycloak from in here too.
# See KEYCLOAK_BACKCHANNEL_UPSTREAM in docker-compose.yaml.
RUN apk add --no-cache bash curl zip python3 socat

EXPOSE 8090

COPY --from=build /app/build/libs/partnerportal.jar /app/partnerportal.jar
COPY --from=build --chmod=775 /app/entrypoint.sh /entrypoint.sh

ENTRYPOINT ["/entrypoint.sh"]
