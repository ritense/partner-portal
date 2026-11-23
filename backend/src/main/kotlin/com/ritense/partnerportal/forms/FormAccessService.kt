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

package com.ritense.partnerportal.forms

import com.ritense.partnerportal.cases.CaseDetailService
import com.ritense.partnerportal.cases.columns
import com.ritense.partnerportal.cases.strings
import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.forms.persistence.PpFormId
import com.ritense.partnerportal.forms.persistence.PpFormRepository
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoTask
import org.springframework.stereotype.Service
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.util.UUID

/**
 * `WAIT` is a sequential form's owner whose turn has not come: their section is theirs to write,
 * but not yet. On the wire it is `wait`, and like `NONE` it carries no values and opens no socket.
 */
enum class FormAccess {
    WRITE,
    READ,
    WAIT,
    NONE,
    ;

    val wire: String get() = name.lowercase()
}

/**
 * Everything [FormAccessService.accessFor] decides on, for one instance of one form on one case.
 *
 * [order] is `meta.sections` as the case lists it; [readySections] the sections whose room is
 * marked ready. [closed] is a form vastgesteld, or one whose task is no longer open in Valtimo:
 * either way nobody writes in it any more.
 */
data class FormContext(
    val participants: Set<String>,
    val behandelaars: Map<String, String>,
    val order: List<String>,
    val sequential: Boolean = false,
    val readySections: Set<String> = emptySet(),
    val closed: Boolean = false,
    val finalisedOn: Instant? = null,
    val finalisedBy: String? = null,
) {
    val sections: Set<String> get() = order.toSet()

    /** In a sequential form, a section waits until every section before it is ready. */
    fun waiting(sectie: String): Boolean = sequential && order.takeWhile { it != sectie }.any { it !in readySections }
}

/** Case visibility is the outer gate and compartment access the inner one, never the reverse. */
@Service
class FormAccessService(
    private val caseDetail: CaseDetailService,
    private val props: PartnerPortalProperties,
    private val forms: PpFormRepository,
    private val rooms: PpRoomRepository,
) {
    fun requireVisible(caseId: String): ValtimoCaseRow = caseDetail.requireVisible(caseId)

    /**
     * The running instance of [definition]: its `instanceColumn` as a string, or null when that is
     * blank — no round is running, and the form is not offered. A form without rounds has `""`.
     */
    fun instanceOf(
        definition: FormDefinition,
        values: JsonNode,
    ): String? {
        val column = definition.instanceColumn ?: return ""
        return values.path(column).asStringOrNull()
    }

    /**
     * [openTasks] is Valtimo's `ALL` list as the caller sees it: the form is open while a task with
     * its task key is open on this case.
     */
    fun contextOf(
        case: ValtimoCaseRow,
        definition: FormDefinition,
        values: JsonNode,
        instance: String,
        openTasks: List<ValtimoTask>,
    ): FormContext {
        val caseUuid = runCatching { UUID.fromString(case.id) }.getOrNull()
        val form = caseUuid?.let { forms.findById(PpFormId(it, definition.key, instance)).orElse(null) }
        val ready =
            caseUuid
                ?.let { rooms.findAllByCaseIdAndKind(it, PpRoom.KIND_COMPARTMENT) }
                .orEmpty()
                .filter { it.readyOn != null }
                .mapNotNull { room -> room.compartmentKey?.let { FormRoomKey.parse(it) } }
                .filter { it.formKey == definition.key && it.instance == instance }
                .mapNotNull { definition.compartment(it.compartmentKey)?.sectie }
                .toSet()
        val taskOpen = openTasks.any { it.caseDocumentId == case.id && it.taskDefinitionKey == definition.taskKey }

        return FormContext(
            participants = case.columns().strings(props.case.columns.participants).toSet(),
            behandelaars =
                definition.compartments
                    .mapNotNull { it.sectie }
                    .distinct()
                    .mapNotNull { sectie -> values.path(behandelaarColumn(sectie)).asStringOrNull()?.let { sectie to it } }
                    .toMap(),
            order = values.path(SECTIONS_COLUMN).mapNotNull { it.asStringOrNull() }.distinct(),
            sequential = definition.orderColumn?.let { values.path(it).asStringOrNull() } == SEQUENTIAL,
            readySections = ready,
            closed = form?.finalisedOn != null || !taskOpen,
            finalisedOn = form?.finalisedOn,
            finalisedBy = form?.finalisedBy,
        )
    }

    fun mayFinalise(
        roles: Set<String>,
        context: FormContext,
    ): Boolean = isCoordinator(roles) && !context.closed

    /** Who may vaststellen at all: a realm role, because the Zorginstituut is on no case's participants. */
    fun isCoordinator(roles: Set<String>): Boolean = props.case.coordinatorRole in roles

    /** Null is not `NONE`: a compartment whose section this case does not run is never offered at all. */
    fun accessFor(
        compartment: FormCompartment,
        context: FormContext,
        username: String,
        roles: Set<String>,
    ): FormAccess? {
        if (compartment.sectie != null && compartment.sectie !in context.sections) return null

        val granted =
            when {
                compartment.audience.write.any { matches(it, compartment, context, username, roles) } -> FormAccess.WRITE
                compartment.audience.read.any { matches(it, compartment, context, username, roles) } -> FormAccess.READ
                else -> FormAccess.NONE
            }

        // Closing demotes and never promotes, so `NONE` has to survive it; a closed form has no turns.
        return when {
            granted != FormAccess.WRITE -> granted
            context.closed -> FormAccess.READ
            compartment.sectie != null && context.waiting(compartment.sectie) -> FormAccess.WAIT
            else -> FormAccess.WRITE
        }
    }

    private fun matches(
        clause: String,
        compartment: FormCompartment,
        context: FormContext,
        username: String,
        roles: Set<String>,
    ): Boolean =
        when {
            clause == FormAudience.OWNER -> context.behandelaars[compartment.sectie] == username
            clause == FormAudience.PARTICIPANTS -> username in context.participants
            clause.startsWith(FormAudience.ROLE_PREFIX) -> clause.removePrefix(FormAudience.ROLE_PREFIX) in roles
            else -> false
        }
}

private fun JsonNode.asStringOrNull(): String? = takeIf { it.isValueNode && !it.isNull }?.asString()?.takeIf { it.isNotBlank() }
