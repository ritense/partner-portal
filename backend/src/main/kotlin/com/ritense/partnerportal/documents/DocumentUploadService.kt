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

import com.ritense.partnerportal.api.generated.model.CaseDocumentDto
import com.ritense.partnerportal.cases.CaseDetailService
import com.ritense.partnerportal.valtimo.ValtimoClient
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile

/**
 * The first write in this repository, and the whole of it: stage, register, attach.
 *
 * Also the only one. A committed version is another file on the case, so
 * [DocumentVersionService] puts its snapshot there through [store] rather than through a second
 * copy of the same four calls — one choreography, one place for it to be wrong.
 *
 * The portal never sees the bucket. Valtimo mints a signed URL, the portal PUTs the bytes at it
 * server-to-server, Valtimo registers the object that is now there, and the case is given the
 * resource. Two lines that must not be crossed: the portal holds no bucket credentials — the URL
 * comes from Valtimo — and it never computes an object key, because the key layout is Valtimo's
 * implementation detail and the moment we derive it an upgrade can break us silently.
 *
 * On failures. Every step is a thrown failure in Valtimo's sense — 403, 404, 5xx as RFC 7807 —
 * so [com.ritense.partnerportal.exceptions.AppExceptionHandler] already carries them straight
 * through and a 403 there is a 403 here. Valtimo's *other* idiom, business failures as 200/400
 * with an `errors` array (the reason [com.ritense.partnerportal.valtimo.ValtimoFailure] exists),
 * belongs to the form and process-document endpoints; none of the four calls below is one, so
 * nothing here constructs it.
 *
 * What a mid-sequence failure leaves behind is worth stating rather than hiding: bytes in the
 * bucket with no resource if `register` fails, or a registered resource on no case if `attach`
 * does. Neither is visible in either UI — the Documenten tab and Valtimo both read the case's
 * `relatedFiles` — and cleaning them up means a `DELETE /api/v1/resource/{id}` whose PBAC
 * behaviour nothing here has verified. Left as garbage, deliberately, and said out loud.
 */
@Service
class DocumentUploadService(
    private val valtimo: ValtimoClient,
    private val caseDetail: CaseDetailService,
    private val documents: DocumentListService,
) {
    fun upload(
        caseId: String,
        file: MultipartFile,
    ): CaseDocumentDto {
        // The same predicate the list and the download use: a case absent from this user's search
        // result is a case they may not write to either.
        caseDetail.requireVisible(caseId)

        val resourceId = store(caseId, displayName(file), file.bytes)
        return documents.row(caseId, resourceId)
    }

    /**
     * The choreography itself, without the authorization or the read-back — so that a version
     * snapshot is put on a case by the same four calls in the same order as an upload, rather
     * than by a second copy of them that could drift.
     *
     * Deliberately not public: the caller has to have established that this user may write to
     * this case, because nothing here does. [upload] asks the search predicate;
     * [DocumentVersionService.commit] asks it of the document's own case.
     */
    internal fun store(
        caseId: String,
        fileName: String,
        bytes: ByteArray,
    ): String {
        val signed = valtimo.signUpload(fileName)
        valtimo.putBytes(signed.url, bytes)
        val resourceId = valtimo.registerResource(signed.key, fileName, bytes.size.toLong())
        valtimo.attachToCase(caseId, resourceId)

        logger.info { "Attached '$fileName' ($resourceId) to case $caseId" }
        return resourceId
    }

    /**
     * The name the file is stored and listed under. Only the base name: a browser may send a path
     * and Valtimo builds an object key from whatever it is given.
     */
    private fun displayName(file: MultipartFile): String =
        file.originalFilename
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("The uploaded part carries no filename")

    companion object {
        private val logger = KotlinLogging.logger {}
    }
}
