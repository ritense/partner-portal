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
 * How a comment names the person who wrote it. `pp_message.author` holds a username, because that
 * is what Valtimo's `$.participants` rule matches on, but a panel full of
 * `m.devries@neurologie.nl` reads like a mail client.
 *
 * There is nowhere to look one up: an OIDC token names its own bearer and nobody else, and
 * Valtimo exposes no user directory. So `partnerportal.participants[username].name` first — the
 * same demo-grade config that supplies the `Betrokken:` labels — and [derive] for anybody not in
 * it, which is wrong for names with particles (`m.devries` → `M. Devries`).
 */
object AuthorLabel {
    /**
     * `j.jansen@farmabv.nl` → `J. Jansen`. Anything not shaped like `first.last@host` is returned
     * unchanged rather than mangled.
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
