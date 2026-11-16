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
import {useState} from 'react'
import {useTranslation} from 'react-i18next'
import {FileUploader, Modal} from '@carbon/react'
import {MAX_UPLOAD_BYTES, uploadDocument} from '@/api/documents'

interface UploadDocumentModalProps {
    caseId: string
    onClose: () => void
    onUploaded: (naam: string) => void
}

/**
 * Advisory only — the browser uses it to filter the picker and nothing more, so the backend and
 * Valtimo are still the ones that decide what a case may hold. Kept broad for the same reason the
 * list marks only some extensions `Bewerkbaar`: a partner's evidence is as often a PDF or a
 * spreadsheet as it is a document the portal can open.
 */
const ACCEPTED = ['.docx', '.doc', '.odt', '.rtf', '.txt', '.md', '.html', '.pdf', '.xlsx', '.csv', '.png', '.jpg', '.jpeg']

/**
 * `+ Document toevoegen`, in a Carbon `Modal`.
 *
 * Carbon's `FileUploader` is presentational: it manages a file picker and a filename list and
 * uploads nothing by itself, so the fetch, the size check and the error handling are ours. The
 * component is mounted only while the modal is open, which is what resets its internal list
 * between uploads.
 *
 * It does not refresh the table itself — the caller invalidates the documents query, so the row
 * that appears is the row the server returns rather than one assembled in the browser.
 */
export function UploadDocumentModal({caseId, onClose, onUploaded}: UploadDocumentModalProps) {
    const {t} = useTranslation()
    const [file, setFile] = useState<File | null>(null)
    const [error, setError] = useState<string | null>(null)
    const [isUploading, setUploading] = useState(false)

    const select = (selected: File | undefined) => {
        setError(null)
        if (selected && selected.size > MAX_UPLOAD_BYTES) {
            // The backend answers 413 on the same number; saying it here saves the round trip.
            setFile(null)
            setError(t('caseDetail.documenten.upload.tooLarge', {max: MAX_UPLOAD_BYTES / 1024 / 1024}))
            return
        }
        setFile(selected ?? null)
    }

    const submit = () => {
        if (!file || isUploading) return
        setUploading(true)
        setError(null)
        uploadDocument(caseId, file)
            .then((document) => onUploaded(document.naam))
            .catch((err: unknown) => {
                setError(err instanceof Error ? err.message : t('caseDetail.documenten.upload.failed'))
            })
            .finally(() => setUploading(false))
    }

    return (
        <Modal
            open
            modalHeading={t('caseDetail.documenten.upload.title')}
            primaryButtonText={t('caseDetail.documenten.upload.submit')}
            secondaryButtonText={t('caseDetail.documenten.upload.cancel')}
            primaryButtonDisabled={!file || isUploading}
            preventCloseOnClickOutside={isUploading}
            onRequestClose={() => {
                if (!isUploading) onClose()
            }}
            onRequestSubmit={submit}
        >
            <p className="upload-document__intro">{t('caseDetail.documenten.upload.intro')}</p>

            <FileUploader
                accept={ACCEPTED}
                buttonKind="tertiary"
                buttonLabel={t('caseDetail.documenten.upload.button')}
                filenameStatus={isUploading ? 'uploading' : 'edit'}
                iconDescription={t('caseDetail.documenten.upload.remove')}
                labelDescription={t('caseDetail.documenten.upload.hint', {
                    max: MAX_UPLOAD_BYTES / 1024 / 1024,
                })}
                labelTitle={t('caseDetail.documenten.upload.label')}
                multiple={false}
                name="file"
                // Carbon hands back its own view of the list rather than the input element, and
                // it is the one to trust: `multiple` is off, so there is at most one entry.
                onChange={(_event, data) => select(data?.currentFiles[0]?.file)}
                onDelete={() => select(undefined)}
            />

            {error && (
                <p className="upload-document__error" role="alert">
                    {error}
                </p>
            )}
        </Modal>
    )
}
