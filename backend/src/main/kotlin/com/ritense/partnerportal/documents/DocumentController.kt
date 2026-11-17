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

import com.ritense.partnerportal.api.generated.endpoint.GetCaseDocuments
import org.springframework.web.bind.annotation.RestController

@RestController
class DocumentController(
    private val documentListService: DocumentListService,
) : GetCaseDocuments.Handler {
    override suspend fun getCaseDocuments(request: GetCaseDocuments.Request): GetCaseDocuments.Response<*> =
        GetCaseDocuments.Response200(body = documentListService.list(request.path.caseId))
}
