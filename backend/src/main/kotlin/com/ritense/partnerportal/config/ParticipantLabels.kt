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

package com.ritense.partnerportal.config

/**
 * How the portal names a person, in one place.
 *
 * Every name the portal has to print starts life as a username: Valtimo's `$.participants` is a
 * flat array of them, because that is what its own participants rule matches on, and a task's
 * assignee is one too. A username is not a name and there is nowhere to look one up — an OIDC
 * token names its own bearer and nobody else, and Valtimo exposes no user directory. So
 * `partnerportal.participants[username]` first, and [derive] for everybody not in it.
 *
 * What that fallback must *not* do is print the username itself. A real case definition hands a
 * section to whatever contact the dossier names, and those are people no portal config knows:
 * `Betrokken: … h.mulder@ziekenhuizen.test` and `Voorbehouden aan h.mulder@ziekenhuizen.test` read
 * like a mail client, and they publish one person's address to every reader of the case.
 */
object ParticipantLabels {
    /**
     * `j.jansen@farmabv.nl` → `J. Jansen`, `h.mulder@ziekenhuizen.test` → `H. Mulder`. The domain
     * is never part of the answer: a local part that is not `first.last` is capitalised rather than
     * taken apart (`inkoop@…` → `Inkoop`). A username that is not an address at all is returned
     * unchanged, because inventing initials for `admin` would be worse than printing it.
     *
     * Wrong for names with particles (`m.devries` → `M. Devries`), which is why the config carries
     * a `name` for everyone the demo knows by sight.
     */
    fun derive(username: String): String {
        if (!username.contains('@')) return username

        val parts =
            username
                .substringBefore('@')
                .split('.', '_', '-')
                .filter { it.isNotBlank() }
        if (parts.isEmpty()) return username
        if (parts.size == 1) return parts.single().replaceFirstChar { it.uppercaseChar() }

        val initials = parts.dropLast(1).joinToString(" ") { "${it.first().uppercaseChar()}." }
        val family = parts.last().replaceFirstChar { it.uppercaseChar() }
        return "$initials $family"
    }
}

/** How this person is named: a comment's author, a gereedmelding, a vaststelling. */
fun PartnerPortalProperties.nameOf(username: String): String = participants[username]?.name ?: ParticipantLabels.derive(username)

/**
 * Which party this person is here as: the `Betrokken:` line and a locked section's owner.
 *
 * `Betrokken:` names parties, not people — a dossier is between organisations and the line is read
 * as the list of them. So the username is resolved by party first: this person, then the party
 * every address at their domain belongs to, and only then their own name, for an address whose
 * domain this config does not know either.
 *
 * The domain is what makes this hold for people no configuration can list in advance. A case
 * definition pulls its contacts out of the dossier — `tsg.partijcontacten.<partij>.behandelaar` —
 * so involving the WAR puts `w.hendriks@war.test` on `$.participants`, and nothing on the case
 * says which party that is: a contact who holds no section task has no team for the portal to read
 * it off. Their domain does, and one entry per party covers every contact the party ever sends.
 */
fun PartnerPortalProperties.organisationOf(username: String): String =
    participants[username]?.organisation
        ?: participantDomains[username.domain()]?.organisation
        ?: ParticipantLabels.derive(username)

/** The role the `Betrokken:` line puts after a party, blank when nothing says. */
fun PartnerPortalProperties.roleOf(username: String): String =
    participants[username]?.role
        ?: participantDomains[username.domain()]?.role
        ?: ""

private fun String.domain(): String = substringAfter('@', missingDelimiterValue = "").lowercase()
