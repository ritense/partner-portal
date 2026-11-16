#!/bin/sh

# Keycloak, as the browser knows it, from inside this container.
#
# Keycloak runs in dynamic-hostname mode (docker-compose.yaml explains why it has to), so it
# decides what to put in a token's `iss` — and what to insist `iss` says when that token comes
# back — from the Host header of whichever request it is serving. A browser logging in at
# localhost:8081 gets tokens issued by localhost:8081; redeem the refresh token for those at
# keycloak:8081 and Keycloak refuses its own token:
#
#   invalid_grant: Invalid token issuer. Expected 'http://keycloak:8081/auth/realms/valtimo'
#
# Rather than tell this app to use two different names for one Keycloak and then lose that
# argument every four minutes, give it one name that is true: forward 127.0.0.1:8081 to wherever
# Keycloak actually is, and let every OIDC URL in here read localhost:8081, exactly as the
# browser's do. The JVM then sends Host: localhost:8081, Keycloak resolves the same issuer it
# resolved for the browser, and the refresh succeeds.
#
# Unset in the dev loop, where this app runs on the host and localhost:8081 is already Keycloak.
# The loop restarts the forwarder if it ever dies, because a dead one is not an error anybody
# would see until a session silently failed to refresh — which is the bug this exists to fix.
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
# as 127.0.0.1 — so pin the JVM to IPv4 rather than leave which one it picks to resolver order.
# Nothing in this stack is reachable over IPv6 anyway.
OPTS="$OPTS -Djava.net.preferIPv4Stack=true"
JWDP="-agentlib:jdwp=transport=dt_socket,server=y,address=*:8000,suspend=n"
java $OPTS $(if [ "$DEBUG" = "true" ]; then echo -n "$JWDP "; else echo -n " "; fi)-jar /app/partnerportal.jar
