/*
 * Copyright 2026 Ritense BV, the Netherlands.
 *
 * Licensed under EUPL, Version 1.2 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

/**
 * Runtime configuration injected as a `window.*` global by `entrypoint.sh`
 * (`envsubst < config.template.js > config.js`) and loaded via a blocking
 * `<script src="/config.js">` in index.html before the React bundle. This is the
 * build-once / configure-at-runtime seam: one image serves every environment.
 *
 * The BFF holds the Keycloak client and the end user's token — the browser never talks
 * to Keycloak or Valtimo directly — so the only runtime value the PP frontend itself
 * needs is where to send an admin to the Valtimo UI (the Beheer placeholder page).
 */
declare global {
    interface Window {
        PP_VALTIMO_FRONTEND_URL: string
    }
}

export {}
