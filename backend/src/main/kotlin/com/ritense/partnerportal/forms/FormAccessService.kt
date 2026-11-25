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
import com.ritense.partnerportal.forms.persistence.PpFormId
import com.ritense.partnerportal.forms.persistence.PpFormRepository
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import org.springframework.stereotype.Service
import java.time.Instant
import java.util.UUID

enum class FormAccess {
    WRITE,
    READ,
    NONE,
    ;

    val wire: String get() = name.lowercase()
}

data class FormContext(
    val participants: Set<String>,
    val holders: Map<String, SectionHolder>,
    val sections: Set<String>,
    val finalisedOn: Instant? = null,
    val finalisedBy: String? = null,
)

/** Case visibility is the outer gate and compartment access the inner one, never the reverse. */
@Service
class FormAccessService(
    private val caseDetail: CaseDetailService,
    private val props: PartnerPortalProperties,
    private val forms: PpFormRepository,
) {
    fun requireVisible(caseId: String): ValtimoCaseRow = caseDetail.requireVisible(caseId)

    /** [sections] is sectie -> who holds its form task: those tasks are what make a section active. */
    fun contextOf(
        case: ValtimoCaseRow,
        formKey: String,
        sections: Map<String, SectionHolder>,
    ): FormContext {
        val form =
            runCatching { UUID.fromString(case.id) }.getOrNull()?.let { forms.findById(PpFormId(it, formKey)).orElse(null) }

        return FormContext(
            participants = case.columns().strings(props.case.columns.participants).toSet(),
            holders = sections,
            sections = sections.keys,
            finalisedOn = form?.finalisedOn,
            finalisedBy = form?.finalisedBy,
        )
    }

    fun mayFinalise(roles: Set<String>): Boolean = props.case.coordinatorRole in roles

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

        // Finalisation demotes and never promotes, so `NONE` has to survive it.
        return if (context.finalisedOn != null && granted == FormAccess.WRITE) FormAccess.READ else granted
    }

    private fun matches(
        clause: String,
        compartment: FormCompartment,
        context: FormContext,
        username: String,
        roles: Set<String>,
    ): Boolean =
        when {
            clause == FormAudience.OWNER -> owns(context.holders[compartment.sectie], username)
            clause == FormAudience.PARTICIPANTS -> username in context.participants
            clause.startsWith(FormAudience.ROLE_PREFIX) -> clause.removePrefix(FormAudience.ROLE_PREFIX) in roles
            else -> false
        }

    /** An assignee narrows the section to one person; otherwise its team holds it. */
    private fun owns(
        holder: SectionHolder?,
        username: String,
    ): Boolean =
        when {
            holder == null -> false
            holder.assignee != null -> holder.assignee == username
            else -> holder.offeredToMe
        }
}
