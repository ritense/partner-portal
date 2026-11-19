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

import com.ritense.partnerportal.api.generated.endpoint.FinaliseForm
import com.ritense.partnerportal.api.generated.endpoint.GetCaseForm
import com.ritense.partnerportal.api.generated.endpoint.MarkSectionReady
import com.ritense.partnerportal.api.generated.endpoint.WithdrawSectionReady
import org.springframework.web.bind.annotation.RestController

interface FormApi :
    FinaliseForm.Handler,
    GetCaseForm.Handler,
    MarkSectionReady.Handler,
    WithdrawSectionReady.Handler

@RestController
class FormController(
    private val forms: FormService,
) : FormApi {
    override suspend fun getCaseForm(request: GetCaseForm.Request): GetCaseForm.Response<*> =
        GetCaseForm.Response200(body = forms.form(request.path.caseId, request.path.formKey))

    override suspend fun markSectionReady(request: MarkSectionReady.Request): MarkSectionReady.Response<*> =
        MarkSectionReady.Response200(
            body =
                forms.markReady(
                    request.path.caseId,
                    request.path.formKey,
                    request.path.sectionKey,
                    request.body.waarden,
                    request.body.baseline,
                ),
        )

    override suspend fun withdrawSectionReady(request: WithdrawSectionReady.Request): WithdrawSectionReady.Response<*> =
        WithdrawSectionReady.Response200(
            body = forms.withdrawReady(request.path.caseId, request.path.formKey, request.path.sectionKey),
        )

    override suspend fun finaliseForm(request: FinaliseForm.Request): FinaliseForm.Response<*> =
        FinaliseForm.Response200(body = forms.finalise(request.path.caseId, request.path.formKey, request.body.compartments))
}
