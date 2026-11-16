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

package com.ritense.partnerportal.documents

import java.util.UUID

/**
 * Somebody else is importing this document's Valtimo file, or already has.
 *
 * Not a failure — it is the expected answer for every client but the first — but it has to be a
 * distinguishable one. A loser that mistook this for a win would import the file a second time,
 * and a CRDT merges rather than overwrites, so the duplicate would be permanent.
 * [com.ritense.partnerportal.exceptions.AppExceptionHandler] turns it into the 409 the browser
 * reads as "leave it alone; their import will arrive over the socket".
 */
class SeedAlreadyClaimedException(
    documentId: UUID,
) : RuntimeException("Document $documentId has already been seeded")
