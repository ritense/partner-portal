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
import {Modal} from '@carbon/react'
import {commitVersion} from '@/api/documentVersions'
import {MAX_UPLOAD_BYTES} from '@/api/documents'
import {documentFromEditor, type EditorContent} from '@/pages/case-detail/exportDocument'
import {versionLabel} from '@/pages/case-detail/versionLabel'

interface CommitVersionModalProps {
    documentId: string
    /** What the next commit will be called, so the modal can say it before it happens. */
    nextVersion: number
    /** Serializes the live editor at submit, not at open: somebody else may type between the two. */
    content: EditorContent
    /** The live file's name, which is what decides the type the version is written back out to. */
    fileName: string
    onClose: () => void
    onCommitted: (version: number) => void
}

/**
 * `Versie vastleggen`. No label field: a version is identified by its number alone, and the modal
 * exists only to state what is about to happen before it happens.
 */
export function CommitVersionModal({
    documentId,
    nextVersion,
    content,
    fileName,
    onClose,
    onCommitted,
}: CommitVersionModalProps) {
    const {t} = useTranslation()
    const [error, setError] = useState<string | null>(null)
    const [isCommitting, setCommitting] = useState(false)

    const submit = () => {
        if (isCommitting) return
        // Before the conversion, not after it: writing a `.docx` for a long document is not
        // instant, and nothing should look idle while it runs.
        setCommitting(true)
        setError(null)
        documentFromEditor(content, fileName)
            // The writer's own message is English and about OOXML. What the user needs is the one
            // fact that matters, in their own language: the version was not created.
            .catch(() => {
                throw new Error(t('caseDetail.editor.versions.convertFailed'))
            })
            .then((file) => {
                // The commit inherits `spring.servlet.multipart.max-file-size` now that it is an
                // upload, so an oversized version is refused here rather than coming back a 413.
                if (file.size > MAX_UPLOAD_BYTES) {
                    throw new Error(
                        t('caseDetail.documenten.upload.tooLarge', {
                            max: MAX_UPLOAD_BYTES / 1024 / 1024,
                        }),
                    )
                }
                return commitVersion(documentId, file)
            })
            .then((version) => onCommitted(version.version))
            .catch((err: unknown) => {
                // One catch for every leg: a conversion that cannot be performed, a version too
                // large to send and a commit the server refuses are the same thing to the user —
                // no version was created, and the text on screen is untouched.
                setError(err instanceof Error ? err.message : t('caseDetail.editor.versions.failed'))
            })
            .finally(() => setCommitting(false))
    }

    return (
        <Modal
            open
            modalHeading={t('caseDetail.editor.versions.commitTitle')}
            primaryButtonText={t('caseDetail.editor.versions.commitSubmit')}
            secondaryButtonText={t('caseDetail.editor.versions.cancel')}
            primaryButtonDisabled={isCommitting}
            preventCloseOnClickOutside={isCommitting}
            onRequestClose={() => {
                if (!isCommitting) onClose()
            }}
            onRequestSubmit={submit}
        >
            <p className="commit-version__intro">
                {t('caseDetail.editor.versions.commitIntro', {versie: versionLabel(nextVersion)})}
            </p>

            {error && (
                <p className="commit-version__error" role="alert">
                    {error}
                </p>
            )}
        </Modal>
    )
}
