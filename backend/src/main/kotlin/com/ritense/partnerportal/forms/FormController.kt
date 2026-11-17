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

import com.ritense.partnerportal.api.generated.endpoint.GetCaseForm
import org.springframework.web.bind.annotation.RestController

interface FormApi : GetCaseForm.Handler

@RestController
class FormController(
    private val forms: FormService,
) : FormApi {
    override suspend fun getCaseForm(request: GetCaseForm.Request): GetCaseForm.Response<*> =
        GetCaseForm.Response200(body = forms.form(request.path.caseId))
}
