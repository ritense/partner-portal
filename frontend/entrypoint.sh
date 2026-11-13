#!/bin/sh
echo "[Partnerportaal] Substituting configuration from env vars"

cd /usr/share/nginx/html/
envsubst < config.template.js > config.js
cd -

echo "[Partnerportaal] Done replacing variables in config.js"
