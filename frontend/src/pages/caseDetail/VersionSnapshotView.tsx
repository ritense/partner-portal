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

interface VersionSnapshotViewProps {
    caseId: string
    /** The snapshot's own Valtimo resource id — a file on the case, like any other. */
    resourceId: string
}

/**
 * A committed version, read-only.
 *
 * The snapshot is not held anywhere special: it is the HTML the browser serialized at commit
 * time, registered with Valtimo and attached to the case, so it is fetched through exactly the
 * download endpoint every other file uses — with the two assertions that endpoint already makes,
 * which is why no new authorization appears here.
 *
 * It is rendered through a second, non-collaborative Tiptap instance rather than set as inner
 * HTML. Two reasons, and the first is the important one: ProseMirror parses the HTML against the
 * schema, so anything that is not a node or mark this editor knows about is dropped rather than
 * inserted into the page. The second is that it then looks exactly like the live canvas, because
 * it is the same canvas.
 */
export function VersionSnapshotView({caseId, resourceId}: VersionSnapshotViewProps) {
    const {t} = useTranslation()
    // The fetched state carries the request it answers, rather than being reset in the effect
    // body: switching versions is a prop change, and the previous version's text is not an
    // answer about this one. (It is also the shape the hooks lint rule insists on — clearing it
    // with a synchronous setState would be a cascading render.)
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
            .then((blob) => blob.text())
            .then((text) => {
                if (!cancelled) setState({key, html: text, error: null})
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
    }, [caseId, resourceId, key, t])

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
