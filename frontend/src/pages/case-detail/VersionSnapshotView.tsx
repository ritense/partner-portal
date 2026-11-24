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
import {useEffect, useState} from 'react'
import {useTranslation} from 'react-i18next'
import {SkeletonText} from '@carbon/react'
import {EditorContent, useEditor} from '@tiptap/react'
import StarterKit from '@tiptap/starter-kit'
import {fetchDocumentBlob} from '@/api/documents'
import {documentToHtml} from '@/pages/case-detail/importDocument'

interface VersionSnapshotViewProps {
    caseId: string
    /** The snapshot's own Valtimo resource id — a file on the case, like any other. */
    resourceId: string
    /**
     * The snapshot's own name, which is what says how to read its bytes. Not the live document's:
     * a version committed before a version kept its document's type is an `.html` file on a
     * `.docx` document, and handing those bytes to mammoth would throw on a ZIP that is not one.
     */
    fileName: string
}

/**
 * A committed version, read-only. The snapshot is an ordinary file on the case, fetched through
 * the same download endpoint — and the same two assertions — as any other.
 *
 * The bytes are read by the same converter the import uses, which is what makes this the twin of
 * the editor's seed: `.docx` through mammoth, `.html` verbatim, `.txt` into paragraphs.
 *
 * Rendered through a second, non-collaborative Tiptap instance rather than as inner HTML:
 * ProseMirror parses against the schema, so anything that is not a node or mark this editor
 * knows is dropped rather than inserted into the page.
 */
export function VersionSnapshotView({caseId, resourceId, fileName}: VersionSnapshotViewProps) {
    const {t} = useTranslation()
    // State carries the request it answers: the previous version's text is not an answer about
    // this one, and clearing it with a synchronous setState would be a cascading render.
    const key = `${caseId}/${resourceId}`
    const [state, setState] = useState<{key: string; html: string | null; error: string | null}>({
        key,
        html: null,
        error: null,
    })
    const {html, error} = state.key === key ? state : {html: null, error: null}

    useEffect(() => {
        let cancelled = false

        fetchDocumentBlob(caseId, resourceId)
            .then((blob) => documentToHtml(blob, fileName))
            .then((converted) => {
                if (!cancelled) setState({key, html: converted, error: null})
            })
            .catch((err: unknown) => {
                if (!cancelled) {
                    setState({
                        key,
                        html: null,
                        error: err instanceof Error ? err.message : t('caseDetail.editor.versions.loadFailed'),
                    })
                }
            })

        return () => {
            cancelled = true
        }
    }, [caseId, resourceId, fileName, key, t])

    const editor = useEditor(
        {
            extensions: [StarterKit],
            content: html ?? '',
            editable: false,
            editorProps: {attributes: {class: 'document-editor__content'}},
        },
        [html],
    )

    if (error) {
        return (
            <div className="document-editor__page">
                <p className="document-editor__error" role="alert">
                    {error}
                </p>
            </div>
        )
    }

    if (html === null) {
        return (
            <div className="document-editor__page">
                <SkeletonText paragraph lineCount={8} />
            </div>
        )
    }

    return (
        <div className="document-editor__page document-editor__page--snapshot">
            <EditorContent editor={editor} />
        </div>
    )
}
