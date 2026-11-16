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
 * Somebody else committed this version number while this commit was being written.
 *
 * Rare and recoverable — press the button again and the next number is free — but it must not be
 * a success, because two rows claiming to be version 2 of one document is a version history that
 * cannot be read. [com.ritense.partnerportal.exceptions.AppExceptionHandler] answers 409.
 */
class VersionAlreadyCommittedException(
    documentId: UUID,
    version: Int,
) : RuntimeException("Version $version of document $documentId was committed by someone else")
