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

import com.ritense.partnerportal.cases.testProperties
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test

class ParticipantLabelsTest {
    private val props = testProperties()

    @Test
    fun `a first-last address becomes initials and a family name`() {
        ParticipantLabels.derive("j.jansen@farmabv.nl") shouldBe "J. Jansen"
        ParticipantLabels.derive("h.mulder@ziekenhuizen.test") shouldBe "H. Mulder"
        // Wrong for particles, deliberately: the config carries a `name` for everyone the demo knows.
        ParticipantLabels.derive("m.devries@neurologie.nl") shouldBe "M. Devries"
    }

    @Test
    fun `no address ever reaches a screen, however the local part is spelled`() {
        ParticipantLabels.derive("inkoop@ziekenhuizen.test") shouldBe "Inkoop"
        ParticipantLabels.derive("h.mulder@ziekenhuizen.test") shouldNotContain "@"
    }

    @Test
    fun `a username that is not an address is left exactly as it is`() {
        ParticipantLabels.derive("admin") shouldBe "admin"
        ParticipantLabels.derive("@pakketinstituut.test") shouldBe "@pakketinstituut.test"
    }

    @Test
    fun `configuration wins over the guess, for both the name and the organisation`() {
        props.nameOf("j.jansen@farmabv.nl") shouldBe "J. Jansen"
        props.organisationOf("j.jansen@farmabv.nl") shouldBe "Farma BV"
    }

    /**
     * `Betrokken:` names parties, so a contact the config cannot list in advance — the WR sends
     * whoever it sends — is still read off their domain rather than printed as a person.
     */
    @Test
    fun `a contact nobody listed is named by the party their domain belongs to`() {
        props.organisationOf("w.hendriks@wr.test") shouldBe "Wetenschappelijke Raad (WR)"
        props.organisationOf("h.mulder@ziekenhuizen.test") shouldBe "Inkooporganisaties (ziekenhuizen)"
        props.roleOf("w.hendriks@wr.test") shouldBe ""
    }

    @Test
    fun `a domain is matched however the address is cased`() {
        props.organisationOf("W.Hendriks@WR.test") shouldBe "Wetenschappelijke Raad (WR)"
    }

    /** A comment is written by a person, not by a party: `name` never becomes an organisation. */
    @Test
    fun `naming a person is still naming a person`() {
        props.nameOf("w.hendriks@wr.test") shouldBe "W. Hendriks"
        props.nameOf("h.mulder@ziekenhuizen.test") shouldBe "H. Mulder"
    }

    @Test
    fun `a domain nobody listed falls back to the person`() {
        props.organisationOf("i.jansen@onbekend.test") shouldBe "I. Jansen"
        props.roleOf("i.jansen@onbekend.test") shouldBe ""
    }
}
