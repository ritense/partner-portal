#!/bin/sh

# Keycloak, as the browser knows it, from inside this container.
#
# Keycloak runs in dynamic-hostname mode (docker-compose.yaml explains why it has to), so it
# derives a token's `iss` — and the `iss` it demands when that token comes back — from the Host
# header. Tokens issued to a browser at localhost:8081 are refused when the refresh is redeemed
# at keycloak:8081 ("invalid_grant: Invalid token issuer"). Forwarding 127.0.0.1:8081 to wherever
# Keycloak really is lets every OIDC URL in here read localhost:8081, so the JVM sends the same
# Host header the browser did.
#
# Unset in the dev loop, where this app runs on the host and localhost:8081 is already Keycloak.
# The loop restarts the forwarder if it ever dies, because nobody would see a dead one until a
# session silently failed to refresh.
if [ -n "$KEYCLOAK_BACKCHANNEL_UPSTREAM" ]; then
    echo "Forwarding 127.0.0.1:8081 -> $KEYCLOAK_BACKCHANNEL_UPSTREAM (Keycloak back channel)"
    while :; do
        socat TCP4-LISTEN:8081,bind=127.0.0.1,fork,reuseaddr "TCP:$KEYCLOAK_BACKCHANNEL_UPSTREAM"
        echo "Keycloak back-channel forwarder exited; restarting" >&2
        sleep 1
    done &
fi

OPTS="-XX:InitialHeapSize=1024M -XX:MinRAMPercentage=70 -XX:MaxRAMPercentage=80 -Djava.security.egd=file:/dev/./urandom"
# The forwarder above listens on IPv4 only, and Alpine's /etc/hosts maps localhost to ::1 as well
# as 127.0.0.1 — so pin the JVM to IPv4 rather than leave the choice to resolver order.
OPTS="$OPTS -Djava.net.preferIPv4Stack=true"
JWDP="-agentlib:jdwp=transport=dt_socket,server=y,address=*:8000,suspend=n"
java $OPTS $(if [ "$DEBUG" = "true" ]; then echo -n "$JWDP "; else echo -n " "; fi)-jar /app/partnerportal.jar
