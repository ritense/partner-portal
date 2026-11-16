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
import {versionLabel} from '@/pages/caseDetail/versionLabel'

interface CommitVersionModalProps {
    documentId: string
    /** What the next commit will be called, so the modal can say it before it happens. */
    nextVersion: number
    /**
     * Serializes the live editor, called at submit rather than at open: somebody else may type
     * between the two, and the version should be what the document said when the button was
     * pressed.
     */
    getHtml: () => string
    onClose: () => void
    onCommitted: (version: number) => void
}

/**
 * `Versie vastleggen` — the only place in this editor where anything is "saved" in the sense the
 * prototype's `Wijzigingen opslaan` meant, and the reason that button could be dropped.
 *
 * There is no label field. A version is identified by its number alone (design question 12), and
 * the modal exists to make a deliberate act deliberate: it states what is about to happen —
 * a fixed copy of the text, registered on the dossier, visible to everyone and unchangeable —
 * and then does it.
 */
export function CommitVersionModal({
    documentId,
    nextVersion,
    getHtml,
    onClose,
    onCommitted,
}: CommitVersionModalProps) {
    const {t} = useTranslation()
    const [error, setError] = useState<string | null>(null)
    const [isCommitting, setCommitting] = useState(false)

    const submit = () => {
        if (isCommitting) return
        setCommitting(true)
        setError(null)
        commitVersion(documentId, getHtml())
            .then((version) => onCommitted(version.version))
            .catch((err: unknown) => {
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
