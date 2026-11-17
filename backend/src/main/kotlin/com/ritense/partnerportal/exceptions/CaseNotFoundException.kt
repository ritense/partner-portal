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

package com.ritense.partnerportal.exceptions

/**
 * A case the current partner asked for by id is not in their PBAC-filtered result — either it does
 * not exist or they may not see it, and the two must stay indistinguishable. Answered as a neutral
 * 404 by [AppExceptionHandler], never a 403, so the portal never confirms a case's existence.
 */
class CaseNotFoundException(
    val caseId: String,
) : RuntimeException("Case not found: $caseId")
