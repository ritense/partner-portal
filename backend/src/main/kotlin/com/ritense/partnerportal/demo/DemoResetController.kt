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

import com.ritense.partnerportal.collab.DocumentRoomRegistry
import com.ritense.partnerportal.collab.YRelayHandler
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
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
 *
 * Since documents became real the script is only half the reset. It deletes and re-seeds Valtimo's
 * cases, which means every case id and every resource id on the other side is new — and the
 * portal's own tables are full of rows naming the old ones. Left alone, `pp_document` would point
 * at files that no longer exist, a seeded `.docx` would open with the previous demo's typing still
 * in it (the log is replayed, not re-imported), and the Opmerkingen panel would carry remarks about
 * a case nobody can open. So the second half of the reset is here: clear the portal's half of the
 * world so the next open of a seeded document is a first open.
 */
@RestController
@Profile("demo")
class DemoResetController(
    @param:Value("\${partnerportal.demo.bootstrap-script}") private val script: String,
    @param:Value("\${BOOTSTRAP_KEYCLOAK_URL:http://keycloak:8081/auth}") private val keycloakUrl: String,
    @param:Value("\${BOOTSTRAP_VALTIMO_URL:http://valtimo-backend:8080}") private val valtimoUrl: String,
    private val jdbc: JdbcClient,
    private val rooms: DocumentRoomRegistry,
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
            clearPortalState()
            logger.info { "Demo reset complete" }
            ResponseEntity.ok(mapOf("status" to "ok", "output" to output))
        } else {
            logger.error { "Demo reset failed (exit $exitCode):\n$output" }
            ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(mapOf("status" to "failed", "exitCode" to exitCode.toString(), "output" to output))
        }
    }

    /**
     * The portal's half of the reset: every table whose rows are about a case Valtimo has just
     * thrown away.
     *
     * Sockets first. An editor or form that is open at this moment is attached to a `pp_room` row
     * that is about to stop existing, and its next keystroke would be an insert against a foreign key
     * with nothing behind it. Closing with 1008 is the close code the browser already knows how to
     * answer — the same one [com.ritense.partnerportal.collab.CollabReauthorizer] uses when a
     * user's access lapses — and it is honest enough here: the document they were in is gone.
     * Nobody is normally typing during a reset; this is for the rehearsal where somebody is.
     *
     * Then one statement, naming all seven tables. Postgres refuses to truncate a table that
     * something outside the list still references, so listing them together is both the FK order
     * and the proof that nothing has been forgotten — add a table that points at `pp_room` and
     * omit it here and this fails loudly on the next reset rather than leaving orphans behind.
     * `RESTART IDENTITY` is for `pp_doc_update.seq`, which is otherwise the one thing in the
     * portal that would remember how many demos have been given.
     */
    private fun clearPortalState() {
        val sockets = rooms.snapshot().values.flatten()
        if (sockets.isNotEmpty()) {
            logger.info { "Demo reset: closing ${sockets.size} open editor socket(s)" }
            sockets.forEach { session ->
                runCatching { session.close(YRelayHandler.DENIED) }
                    .onFailure { logger.debug(it) { "Socket ${session.id} was already gone" } }
            }
        }

        jdbc
            .sql(
                """
                TRUNCATE TABLE pp_doc_update,
                               pp_document_version,
                               pp_message,
                               pp_read_state,
                               pp_thread,
                               pp_form,
                               pp_room,
                               pp_task_upload
                RESTART IDENTITY
                """.trimIndent(),
            ).update()
        logger.info { "Demo reset: the portal's documents, versions, comments and staged task files are cleared" }
    }

    companion object {
        private val logger = KotlinLogging.logger {}
    }
}
