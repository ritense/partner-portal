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
import com.ritense.partnerportal.exceptions.AppExceptionHandler
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoSignedUpload
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.RestClientResponseException

/**
 * The upload, with Valtimo mocked out. The choreography is the thing under test — four calls in
 * one order, with the object key read back out of the URL Valtimo minted and never computed —
 * plus what each way it can fail becomes on the wire.
 *
 * That last part runs the real [AppExceptionHandler] over the exception the service lets
 * through, because the status a partner sees is the whole contract of a BFF whose policy is
 * "Valtimo's status, straight through".
 */
class DocumentUploadServiceTest {
    private val valtimo: ValtimoClient = mock()
    private val caseDetail: CaseDetailService = mock()
    private val documents: DocumentListService = mock()
    private val exceptionHandler = AppExceptionHandler()
    private lateinit var service: DocumentUploadService

    private val caseId = "a93c63fa-a9f4-4f48-b7ac-63d03a046ee5"
    private val resourceId = "44d42c58-c5e2-47e1-bc20-858b91442571"
    private val fileName = "Risicoprofiel medicijn X.docx"
    private val key = "2026/11/16/Risicoprofiel medicijn X.docx"
    private val bytes = "PK\u0003\u0004 not really a docx".toByteArray()

    /** As minted: the filename percent-encoded in the path, the signature in the query. */
    private val signedUrl =
        "http://object-store:9000/valtimo/2026/11/16/" +
            "Risicoprofiel%20medicijn%20X.docx?X-Amz-Signature=abc123&X-Amz-Expires=600"

    private val uploaded =
        CaseDocumentDto(
            resourceId = resourceId,
            naam = fileName,
            editable = true,
            versie = "concept",
            gewijzigdDoor = "j.jansen@farmabv.nl",
            datum = "2026-11-16T15:39:46.840Z",
        )

    private fun file(
        name: String? = fileName,
        content: ByteArray = bytes,
    ) = MockMultipartFile("file", name, null, content)

    @BeforeEach
    fun setUp() {
        service = DocumentUploadService(valtimo, caseDetail, documents)
        whenever(caseDetail.requireVisible(caseId)).thenReturn(ValtimoCaseRow(id = caseId))
        whenever(valtimo.signUpload(any())).thenReturn(ValtimoSignedUpload(url = signedUrl, key = key))
        whenever(valtimo.registerResource(any(), any(), any())).thenReturn(resourceId)
        whenever(documents.row(caseId, resourceId)).thenReturn(uploaded)
    }

    @Test
    fun `stages, registers and attaches, in that order, and answers with the new row`() {
        val row = service.upload(caseId, file())

        inOrder(valtimo) {
            verify(valtimo).signUpload(fileName)
            verify(valtimo).putBytes(signedUrl, bytes)
            // The key is the one Valtimo put in the URL, decoded — never derived from an id.
            verify(valtimo).registerResource(key, fileName, bytes.size.toLong())
            verify(valtimo).attachToCase(caseId, resourceId)
        }
        // Not assembled here: createdBy and createdOn are Valtimo's, so the row is read back.
        row shouldBe uploaded
    }

    @Test
    fun `stores the base name, not whatever path the browser sent`() {
        service.upload(caseId, file(name = "C:\\Users\\jansen\\Desktop\\Bijsluiter.docx"))

        argumentCaptor<String>().apply {
            verify(valtimo).signUpload(capture())
            firstValue shouldBe "Bijsluiter.docx"
        }
    }

    @Test
    fun `a case the user cannot see is refused before a single byte moves`() {
        whenever(caseDetail.requireVisible(caseId)).thenThrow(AccessDeniedException("denied"))

        shouldThrow<AccessDeniedException> { service.upload(caseId, file()) }

        verify(valtimo, never()).signUpload(any())
        verify(valtimo, never()).putBytes(any(), any())
        exceptionHandler.handleAccessDenied().statusCode shouldBe HttpStatus.FORBIDDEN
    }

    @Test
    fun `a part with no filename is a bad request, not a file called null`() {
        val thrown = shouldThrow<IllegalArgumentException> { service.upload(caseId, file(name = null)) }

        verify(valtimo, never()).signUpload(any())
        exceptionHandler.handleBadRequest(thrown).statusCode shouldBe HttpStatus.BAD_REQUEST
    }

    @Test
    fun `Valtimo refusing the attach is a 403 here, and no row is reported`() {
        doThrow(clientError(HttpStatus.FORBIDDEN))
            .whenever(valtimo)
            .attachToCase(caseId, resourceId)

        val thrown = shouldThrow<RestClientResponseException> { service.upload(caseId, file()) }

        exceptionHandler.handleValtimoFailure(thrown).statusCode shouldBe HttpStatus.FORBIDDEN
        verify(documents, never()).row(any(), any())
    }

    @Test
    fun `a case that no longer exists is a 404 here`() {
        doThrow(clientError(HttpStatus.NOT_FOUND))
            .whenever(valtimo)
            .attachToCase(caseId, resourceId)

        val thrown = shouldThrow<RestClientResponseException> { service.upload(caseId, file()) }

        exceptionHandler.handleValtimoFailure(thrown).statusCode shouldBe HttpStatus.NOT_FOUND
    }

    @Test
    fun `the store refusing the bytes stops the sequence rather than registering an empty object`() {
        doThrow(
            HttpServerErrorException.create(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Internal Server Error",
                HttpHeaders.EMPTY,
                ByteArray(0),
                null,
            ),
        ).whenever(valtimo).putBytes(eq(signedUrl), any())

        val thrown = shouldThrow<RestClientResponseException> { service.upload(caseId, file()) }

        exceptionHandler.handleValtimoFailure(thrown).statusCode shouldBe HttpStatus.INTERNAL_SERVER_ERROR
        verify(valtimo, never()).registerResource(any(), any(), any())
        verify(valtimo, never()).attachToCase(any(), any())
    }

    private fun clientError(status: HttpStatus): RestClientResponseException =
        HttpClientErrorException.create(
            status,
            status.reasonPhrase,
            HttpHeaders.EMPTY,
            """{"detail":"Unauthorized: Reason: Permission denied"}""".toByteArray(),
            null,
        )
}
