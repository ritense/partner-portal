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
 * Putting a file on a case: sign, PUT, register, attach. [DocumentVersionService] commits its
 * snapshots through [store] rather than a second copy of the same four calls.
 *
 * The portal never sees the bucket. Valtimo mints a signed URL, the portal PUTs the bytes at it
 * server-to-server, and Valtimo registers the object. Two lines that must not be crossed: the
 * portal holds no bucket credentials, and it never computes an object key — the key layout is
 * Valtimo's implementation detail, and deriving it lets an upgrade break us silently.
 *
 * A mid-sequence failure leaves garbage behind: bytes with no resource, or a resource on no case.
 * Neither is visible in either UI, and cleaning up would need a `DELETE /api/v1/resource/{id}`
 * whose PBAC behaviour nothing here has verified. Left deliberately.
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
        caseDetail.requireVisible(caseId)

        val resourceId = store(caseId, displayName(file), file.bytes)
        return documents.row(caseId, resourceId)
    }

    /**
     * Deliberately not public: nothing here checks authorization, so the caller must already have
     * established that this user may write to this case.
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

    /** Base name only: a browser may send a path, and Valtimo keys the object on what it is given. */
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
