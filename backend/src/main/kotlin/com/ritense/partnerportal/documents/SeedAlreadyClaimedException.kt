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
 * Somebody else is importing this document's Valtimo file, or already has. The expected answer
 * for every client but the first, and a 409 rather than a success because a loser that mistook it
 * for a win would import the file again — and a CRDT merges, so the duplicate would be permanent.
 */
class SeedAlreadyClaimedException(
    documentId: UUID,
) : RuntimeException("Document $documentId has already been seeded")
