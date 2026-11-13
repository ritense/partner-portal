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

package com.ritense.partnerportal.demo

import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Re-runs the bootstrap: the same script that configures Valtimo from scratch (case definition,
 * role, permissions, seed cases) is the demo reset. Profile-gated rather than role-gated — the
 * endpoint is absent outside the demo image, which is a shorter answer than "it is protected".
 * There is no button in the UI; Resolved Design Question A dropped the prototype's demo bar
 * along with the persona switcher.
 *
 * The script defaults its own `KEYCLOAK_URL`/`VALTIMO_URL` to `localhost`, which is correct when
 * it runs from the host (the rehearsal loop) but not from inside this container, so those two
 * env vars are overridden on the child process with the container-facing hostnames.
 */
@RestController
@Profile("demo")
class DemoResetController(
    @param:Value("\${partnerportal.demo.bootstrap-script}") private val script: String,
    @param:Value("\${BOOTSTRAP_KEYCLOAK_URL:http://keycloak:8081/auth}") private val keycloakUrl: String,
    @param:Value("\${BOOTSTRAP_VALTIMO_URL:http://valtimo-backend:8080}") private val valtimoUrl: String,
) {
    @PostMapping("/api/demo/reset")
    fun reset(): ResponseEntity<Map<String, String>> {
        logger.info { "Demo reset requested: running $script" }
        val process =
            ProcessBuilder("bash", script)
                .redirectErrorStream(true)
                .apply {
                    environment()["KEYCLOAK_URL"] = keycloakUrl
                    environment()["VALTIMO_URL"] = valtimoUrl
                }.start()
        val output = process.inputStream.bufferedReader().readText()
        val exitCode = process.waitFor()

        return if (exitCode == 0) {
            logger.info { "Demo reset complete" }
            ResponseEntity.ok(mapOf("status" to "ok", "output" to output))
        } else {
            logger.error { "Demo reset failed (exit $exitCode):\n$output" }
            ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(mapOf("status" to "failed", "exitCode" to exitCode.toString(), "output" to output))
        }
    }

    companion object {
        private val logger = KotlinLogging.logger {}
    }
}
