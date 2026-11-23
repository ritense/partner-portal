#!/usr/bin/env python3
# Copyright 2026 Ritense BV, the Netherlands. Licensed under EUPL, Version 1.2.
"""Registers the portal's Valtimo app (backend package `valtimoapp`) and gives every version of the
case a "Documenten samen bewerken" tab. Idempotent: run it as often as you like.

Three things in Valtimo, each found before it is created:
1. the integration (kind APP) at VALTIMO_APP_BASE_URL, signed with VALTIMO_APP_SECRET;
2. one configuration of the plugin `tsg-documenten`, granting exactly what its manifest asks;
3. the case tab, of type `external_plugin`, pointing at that configuration's `documenten` bundle.

The base URL is used by Valtimo's backend *and* by the browser (the tab's iframe and its data
calls go there directly), so it has to resolve in both: `pp-backend` on the compose network, and
on the laptop through an /etc/hosts line `127.0.0.1 pp-backend`.
"""
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

KEYCLOAK = os.environ.get("KEYCLOAK_URL", "http://localhost:8081/auth")
VALTIMO = os.environ.get("VALTIMO_URL", "http://localhost:8080").rstrip("/")
# The local default matches docker-compose.yaml; any real environment sets its own.
SECRET = os.environ.get("VALTIMO_APP_SECRET", "partnerportaal-app-lokaal-geheim")
BASE_URL = os.environ.get("VALTIMO_APP_BASE_URL", "http://pp-backend:8090")
CALLBACK = os.environ.get("VALTIMO_APP_CALLBACK_URL", "http://valtimo-backend:8080")
ORIGINS = [o for o in os.environ.get("VALTIMO_APP_FRONTEND_ORIGINS", "http://localhost:4200").split(",") if o]
CASE = os.environ.get("CASE_DEFINITION_KEY", "tsg-instroom")
PLUGIN_ID, VERSION, BUNDLE = "tsg-documenten", "0.1.0", "documenten"
TAB = {"key": "samen-bewerken", "name": "Documenten samen bewerken"}


def token():
    data = urllib.parse.urlencode({"grant_type": "password", "client_id": "valtimo-console",
                                   "username": "admin", "password": "admin"}).encode()
    with urllib.request.urlopen(f"{KEYCLOAK}/realms/valtimo/protocol/openid-connect/token", data) as r:
        return json.load(r)["access_token"]


TOKEN = None


def call(method, path, body=None):
    req = urllib.request.Request(VALTIMO + path, method=method,
                                 data=None if body is None else json.dumps(body).encode(),
                                 headers={"Authorization": "Bearer " + TOKEN, "Content-Type": "application/json"})
    with urllib.request.urlopen(req) as r:
        raw = r.read()
        return json.loads(raw) if raw else None


def main():
    global TOKEN
    if len(SECRET) < 16:
        print("   skipped: VALTIMO_APP_SECRET is not set (16 characters or more)")
        return
    TOKEN = token()
    base = "/api/management/v1/external-plugin"

    host = next((h for h in call("GET", f"{base}/host") if h["baseUrl"].rstrip("/") == BASE_URL.rstrip("/")), None)
    if host is None:
        host = call("POST", f"{base}/host", {"name": "Partnerportaal", "kind": "APP", "baseUrl": BASE_URL,
                                             "secret": SECRET, "gzacCallbackBaseUrl": CALLBACK,
                                             "frontendOrigins": ORIGINS})
        print(f"   registered the app at {BASE_URL}")

    definition = None
    for _ in range(60):  # Valtimo discovers the plugin right after registering, or on its next poll
        definition = next((d for d in call("GET", f"{base}/definition")
                           if d["pluginId"] == PLUGIN_ID and d["version"] == VERSION and d["hostId"] == host["id"]), None)
        if definition and definition.get("status") == "AVAILABLE":
            break
        time.sleep(2)
    if not definition or definition.get("status") != "AVAILABLE":
        sys.exit(f"FAILED: Valtimo did not discover {PLUGIN_ID} {VERSION} at {BASE_URL}; is pp-backend up with VALTIMO_APP_SECRET?")

    configurations = call("GET", f"{base}/configuration?definitionId={definition['id']}") or []
    configuration = configurations[0] if configurations else None
    if configuration is None:
        endpoints = definition["manifest"]["permissions"]["endpoints"]
        configuration = call("POST", f"{base}/configuration", {
            "definitionId": definition["id"], "title": "Documenten samen bewerken", "properties": {},
            "grantedEndpoints": endpoints, "grantedEvents": [], "grantedCapabilities": [], "grantedEgress": []})
        print(f"   configured {PLUGIN_ID} ({configuration['id']})")

    tab = {**TAB, "type": "external_plugin", "contentKey": f"{configuration['id']}:{BUNDLE}", "showTasks": False,
           "pluginDefinitionKey": PLUGIN_ID, "pluginVersion": VERSION}
    for version in call("GET", f"/api/management/v1/case-definition/{CASE}/version"):
        tabs_path = f"/api/management/v1/case-definition/{CASE}/version/{version['versionTag']}/tab"
        if any(t["key"] == TAB["key"] for t in call("GET", tabs_path)):
            continue
        try:
            call("POST", tabs_path, tab)
            print(f"   tab '{TAB['name']}' on {CASE} {version['versionTag']}")
        except urllib.error.HTTPError as e:  # a finalized version cannot take new tabs
            print(f"   no tab on {CASE} {version['versionTag']}: HTTP {e.code}")


if __name__ == "__main__":
    main()
