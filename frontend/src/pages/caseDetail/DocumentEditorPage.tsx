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
import {useEffect, useMemo, useRef, useState} from 'react'
import {Link, useParams} from 'react-router-dom'
import {useTranslation} from 'react-i18next'
import {Button, SkeletonText, Tag} from '@carbon/react'
import {EditorContent, useEditor} from '@tiptap/react'
import StarterKit from '@tiptap/starter-kit'
import Collaboration from '@tiptap/extension-collaboration'
import {useCaseDetail} from '@/api/caseDetail'
import {claimDocumentImport, useDocumentSession} from '@/api/documentSession'
import {fetchDocumentBlob, useCaseDocuments} from '@/api/documents'
import {errorStatus} from '@/api/mutator'
import {Breadcrumbs} from '@/components/Breadcrumbs'
import {ErrorState} from '@/components/ErrorState'
import {carbonTagType} from '@/pages/dossiers/statusTag'
import {EditorToolbar} from '@/pages/caseDetail/EditorToolbar'
import {documentToHtml} from '@/pages/caseDetail/importDocument'
import {useCollaborativeDoc} from '@/pages/caseDetail/useCollaborativeDoc'

/**
 * `/dossiers/:caseId/documenten/:resourceId` — the collaborative editor.
 *
 * A full page rather than a tab panel, with its own breadcrumb, as the prototype draws it. The
 * route is a sibling of the case's tabs rather than a child, so the tab bar is not on screen
 * while someone is writing.
 *
 * What is deliberately absent from the header is `Wijzigingen opslaan`. The live document *is*
 * the working copy, persisted keystroke by keystroke, and a save button standing next to other
 * people's cursors would undercut the single thing this screen exists to show. `Versie
 * vastleggen` — a snapshot somebody chose to make — is Phase 6 and is the button that survives.
 */
export function DocumentEditorPage() {
    const {t} = useTranslation()
    const {caseId = '', resourceId = ''} = useParams()

    const caseDetail = useCaseDetail(caseId)
    // The filename comes from the list the Documenten tab already fetched, so arriving from a row
    // is instant and a deep link costs one request. There is no second source for a file's name:
    // it is Valtimo's, and `pp_document` deliberately does not copy it.
    const documents = useCaseDocuments(caseId)
    const session = useDocumentSession(caseId, resourceId)
    const {doc, status, synced} = useCollaborativeDoc(session.data?.documentId)

    const file = useMemo(
        () => documents.data?.documents.find((row) => row.resourceId === resourceId),
        [documents.data, resourceId],
    )

    const writable = synced && status === 'connected'

    // Keyed on the Y.Doc alone. Writability is toggled below rather than being a dependency:
    // `useEditor` rebuilds the whole ProseMirror view when its deps change, and a momentary
    // reconnect would then throw away the caret and the selection of someone mid-sentence.
    const editor = useEditor(
        {
            extensions: doc
                ? [
                    // Collaboration owns the undo stack: it has to undo *this* user's changes
                    // rather than the last thing that happened in the document, which is what
                    // StarterKit's own history would do.
                    StarterKit.configure({undoRedo: false}),
                    Collaboration.configure({document: doc}),
                ]
                : [],
            // Nothing types until the server has answered syncStep1. Letting someone write into a
            // not-yet-synced document means writing into an empty one, and the replay that lands
            // a moment later merges rather than replaces — so their sentence would end up inside
            // somebody else's paragraph.
            editable: false,
            editorProps: {attributes: {class: 'document-editor__content'}},
        },
        [doc],
    )

    useEffect(() => {
        editor?.setEditable(writable)
    }, [editor, writable])

    const [importError, setImportError] = useState<string | null>(null)
    // One attempt per mount. The claim itself is settled in the database, but a React effect that
    // re-ran would fire a second pointless request on every status flap.
    const importAttempted = useRef(false)

    useEffect(() => {
        if (!doc || !editor || !synced || !file || !session.data) return
        if (session.data.seeded || importAttempted.current) return

        // The document already has content: somebody imported it before this browser connected,
        // and the replay has just delivered it.
        if (doc.getXmlFragment('default').length > 0) return

        importAttempted.current = true
        let cancelled = false

        void (async () => {
            try {
                // Losing the claim is the normal outcome for everyone but the first opener, and
                // it means doing nothing at all: the winner's import arrives over the socket.
                if (!(await claimDocumentImport(session.data!.documentId))) return
                const blob = await fetchDocumentBlob(caseId, resourceId)
                const html = await documentToHtml(blob, file.naam)
                if (cancelled || doc.getXmlFragment('default').length > 0) return
                editor.commands.setContent(html)
            } catch (error: unknown) {
                if (!cancelled) {
                    setImportError(
                        error instanceof Error ? error.message : t('caseDetail.editor.importFailed'),
                    )
                }
            }
        })()

        return () => {
            cancelled = true
        }
    }, [doc, editor, synced, file, session.data, caseId, resourceId, t])

    const error = session.error ?? caseDetail.error ?? documents.error
    if (error) {
        const denied = errorStatus(error) === 403
        return (
            <div className="document-editor">
                <Breadcrumbs crumbs={crumbsTo(caseId, caseDetail.data?.naam, t)} />
                <ErrorState
                    title={denied ? t('caseDetail.errors.deniedTitle') : t('caseDetail.editor.errorTitle')}
                    description={denied ? t('caseDetail.errors.deniedBody') : t('caseDetail.errors.loadBody')}
                />
            </div>
        )
    }

    if (session.isLoading || caseDetail.isLoading || documents.isLoading || !caseDetail.data) {
        return (
            <div className="document-editor">
                <SkeletonText width="40%" />
                <SkeletonText heading width="55%" />
                <SkeletonText paragraph lineCount={8} />
            </div>
        )
    }

    return (
        <div className="document-editor">
            <Breadcrumbs crumbs={crumbsTo(caseId, caseDetail.data.naam, t, file?.naam)} />

            <header className="document-editor__header">
                <h1 className="document-editor__title">{file?.naam ?? t('caseDetail.editor.untitled')}</h1>
                <div className="document-editor__meta">
                    <span>{t('caseDetail.zaaknummer', {zaaknummer: caseDetail.data.zaaknummer})}</span>
                    {caseDetail.data.status && (
                        <Tag type={carbonTagType(caseDetail.data.status.color)} size="sm">
                            {caseDetail.data.status.title}
                        </Tag>
                    )}
                    <span className="document-editor__status" role="status">
                        {t(`caseDetail.editor.connection.${connectionKey(status, synced)}`)}
                    </span>
                    <Button
                        kind="tertiary"
                        size="md"
                        className="document-editor__close"
                        as={Link}
                        to={`/dossiers/${caseId}/documenten`}
                    >
                        {t('caseDetail.editor.close')}
                    </Button>
                </div>
            </header>

            <div className="document-editor__canvas">
                {editor && <EditorToolbar editor={editor} disabled={!writable} />}
                <div className="document-editor__page">
                    <EditorContent editor={editor} />
                </div>
            </div>

            {importError && (
                <p className="document-editor__error" role="alert">
                    {importError}
                </p>
            )}

            <p className="document-editor__note">{t('caseDetail.editor.note')}</p>
        </div>
    )
}

/** `connecting` and `connected-but-not-yet-synced` read the same to a user: not ready. */
function connectionKey(status: string, synced: boolean): string {
    if (status === 'denied') return 'denied'
    if (status === 'disconnected') return 'disconnected'
    return synced && status === 'connected' ? 'saved' : 'connecting'
}

function crumbsTo(
    caseId: string,
    caseName: string | undefined,
    t: (key: string) => string,
    fileName?: string,
) {
    return [
        {label: t('nav.home'), to: '/'},
        {label: t('nav.dossiers'), to: '/dossiers'},
        ...(caseName ? [{label: caseName, to: `/dossiers/${caseId}/documenten`}] : []),
        ...(fileName ? [{label: fileName}] : []),
    ]
}
