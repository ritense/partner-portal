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

package com.ritense.partnerportal.comments

/**
 * How a comment names the person who wrote it.
 *
 * `pp_message.author` holds a username, because that is what Valtimo's `$.participants` rule
 * matches on and the only identifier this portal can rely on. A username is not a name, though,
 * and a panel full of `m.devries@neurologie.nl` reads like a mail client rather than like the
 * conversation the prototype draws.
 *
 * There is no third place to ask. An OIDC ID token names its own bearer and nobody else, and
 * Valtimo's REST surface exposes no user directory, so the portal genuinely cannot look up
 * somebody else's name. The two answers below are therefore both approximations, in order of
 * preference:
 *
 *  1. `partnerportal.participants[username].name`, which is the same demo-grade configuration
 *     that already supplies the `Betrokken:` line's organisation labels, and which is spelled to
 *     match what Keycloak puts in `displayName` for that person — so the comment, the presence
 *     bar and the header all say the same thing about the same human.
 *  2. [derive], for anybody not in that map. It is a guess about the shape of the username and it
 *     is wrong for names with particles (`m.devries` becomes `M. Devries`, not `M. de Vries`),
 *     which is exactly why option 1 exists and why an unmapped user is worth noticing.
 */
object AuthorLabel {
    /**
     * `j.jansen@farmabv.nl` → `J. Jansen`, matching the initial-plus-surname shape the header
     * builds from the ID token's `given_name` / `family_name`.
     *
     * Anything that does not look like `first.last@host` is returned unchanged rather than
     * mangled: showing the raw username is honest, and inventing a name is not.
     */
    fun derive(username: String): String {
        val parts =
            username
                .substringBefore('@')
                .split('.', '_', '-')
                .filter { it.isNotBlank() }
        if (parts.size < 2) return username

        val initials = parts.dropLast(1).joinToString(" ") { "${it.first().uppercaseChar()}." }
        val family = parts.last().replaceFirstChar { it.uppercaseChar() }
        return "$initials $family"
    }
}
