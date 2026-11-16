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
import {Link, useParams, useSearchParams} from 'react-router-dom'
import {useTranslation} from 'react-i18next'
import {useQueryClient} from '@tanstack/react-query'
import {Button, Dropdown, SkeletonText, Tag} from '@carbon/react'
import {DocumentImport, Save} from '@carbon/react/icons'
import {EditorContent, useEditor} from '@tiptap/react'
import StarterKit from '@tiptap/starter-kit'
import Collaboration from '@tiptap/extension-collaboration'
import CollaborationCaret from '@tiptap/extension-collaboration-caret'
import {useCaseDetail} from '@/api/caseDetail'
import {useCurrentUser} from '@/api/currentUser'
import {claimDocumentImport, useDocumentSession} from '@/api/documentSession'
import {useDocumentVersions} from '@/api/documentVersions'
import {fetchDocumentBlob, useCaseDocuments} from '@/api/documents'
import {getGetCaseDocumentsQueryKey, getListDocumentVersionsQueryKey} from '@/api/generated'
import {errorStatus} from '@/api/mutator'
import {Breadcrumbs} from '@/components/Breadcrumbs'
import {ErrorState} from '@/components/ErrorState'
import {useToast} from '@/contexts/ToastContext'
import {carbonTagType} from '@/pages/dossiers/statusTag'
import {CommentPanel} from '@/pages/caseDetail/CommentPanel'
import {CommitVersionModal} from '@/pages/caseDetail/CommitVersionModal'
import {EditorToolbar} from '@/pages/caseDetail/EditorToolbar'
import {documentToHtml} from '@/pages/caseDetail/importDocument'
import {PresenceBar} from '@/pages/caseDetail/PresenceBar'
import {presenceColour} from '@/pages/caseDetail/presenceColour'
import {versionLabel} from '@/pages/caseDetail/versionLabel'
import {VersionSnapshotView} from '@/pages/caseDetail/VersionSnapshotView'
import type {CollabUser} from '@/pages/caseDetail/useCollaborativeDoc'
import {useCollaborativeDoc} from '@/pages/caseDetail/useCollaborativeDoc'

/** What the version dropdown holds: the live document, then every committed snapshot. */
interface VersionOption {
    id: string
    label: string
    /** `null` is the working copy — the one thing in the list that is not a snapshot. */
    version: number | null
    resourceId?: string
}

/** The file types `Word-bestand inlezen` will open, matching what `documentToHtml` can read. */
const IMPORTABLE = '.docx,.html,.htm,.txt,.md'

/**
 * `/dossiers/:caseId/documenten/:resourceId` — the collaborative editor.
 *
 * There is no `Wijzigingen opslaan`: the live document is the working copy, persisted keystroke
 * by keystroke. `Versie vastleggen` is not a save but a decision to fix a copy of the text onto
 * the dossier, where Valtimo can see it.
 *
 * Which version is on screen is in the URL (`?versie=1`), so it is a link somebody can send.
 */
export function DocumentEditorPage() {
    const {t} = useTranslation()
    const {caseId = '', resourceId = ''} = useParams()
    const [searchParams, setSearchParams] = useSearchParams()
    const queryClient = useQueryClient()
    const {addToast} = useToast()

    const caseDetail = useCaseDetail(caseId)
    // The filename comes from the list the Documenten tab already fetched. There is no second
    // source for it: it is Valtimo's, and `pp_document` deliberately does not copy it.
    const documents = useCaseDocuments(caseId)
    const session = useDocumentSession(caseId, resourceId)

    // Memoized because the hook announces it from an effect: a fresh object each render would
    // re-announce each render, and awareness updates reach everyone in the room.
    const {user} = useCurrentUser()
    const me = useMemo<CollabUser | undefined>(
        () =>
            user
                ? {username: user.username, name: user.displayName, colour: presenceColour(user.username)}
                : undefined,
        [user],
    )

    const {doc, awareness, status, synced, peers, commentsRevision, saveRejected} =
        useCollaborativeDoc(session.data?.documentId, me)

    const file = useMemo(
        () => documents.data?.documents.find((row) => row.resourceId === resourceId),
        [documents.data, resourceId],
    )

    // The only thing `@` in a comment resolves against. Deduplicated: two people from one
    // organisation are one mentionable party.
    const organisations = useMemo(
        () => [...new Set((caseDetail.data?.participants ?? []).map((p) => p.organisation))],
        [caseDetail.data],
    )

    const {versions} = useDocumentVersions(session.data?.documentId)
    const latestVersion = versions.reduce((highest, row) => Math.max(highest, row.version), 0)

    const viewing = Number(searchParams.get('versie')) || null
    const viewed = viewing ? versions.find((row) => row.version === viewing) : undefined
    // A `?versie=` naming a version that does not exist shows the live document rather than an
    // error: most likely a link sent before the commit it names was made.
    const showingSnapshot = viewed !== undefined

    // `bound` is the same condition the extensions are gated on: until it holds, the editor on
    // screen is a plain StarterKit one attached to no Y.Doc, and anything typed into it would be
    // discarded the moment the real one replaces it.
    const bound = Boolean(doc && awareness && me)
    const writable = bound && synced && status === 'connected' && !showingSnapshot

    // Writability is toggled below rather than being a dependency: `useEditor` rebuilds the
    // whole ProseMirror view when its deps change, so a momentary reconnect would throw away the
    // caret and selection of someone mid-sentence.
    const editor = useEditor(
        {
            // All three of `doc`, `awareness` and `me` or none of them, because they resolve at
            // different moments and `useEditor` rebuilds whenever one of them lands. Rebuilding a
            // *bound* editor destroys its ProseMirror view and binds a fresh empty one, and
            // y-prosemirror writes that empty document into the Y.Doc — deleting everyone's text.
            // Gating on all three means exactly one editor is ever bound to the document.
            //
            // StarterKit stays outside the gate: an empty extensions array hands ProseMirror a
            // schema with no node types at all, which throws "Schema is missing its top node type".
            extensions: [
                // Collaboration owns the undo stack: it undoes *this* user's changes rather
                // than the last thing that happened in the document, as StarterKit would.
                StarterKit.configure({undoRedo: false}),
                ...(doc && awareness && me
                    ? [
                        Collaboration.configure({document: doc}),
                        // The extension wants a "provider" but reads nothing off it except
                        // `.awareness`, so it gets the channel the hook owns rather than the
                        // socket. It writes `user` into the local awareness state when its
                        // plugin starts, overwriting the name the hook announced.
                        CollaborationCaret.configure({
                            provider: {awareness},
                            user: {username: me.username, name: me.name, color: me.colour},
                        }),
                    ]
                    : []),
            ],
            // Nothing types until the server has answered syncStep1: writing into a not-yet-
            // synced document writes into an empty one, and the replay merges rather than
            // replaces, landing the sentence inside somebody else's paragraph.
            editable: false,
            editorProps: {attributes: {class: 'document-editor__content'}},
        },
        [doc, awareness, me],
    )

    useEffect(() => {
        editor?.setEditable(writable)
    }, [editor, writable])

    const [importError, setImportError] = useState<string | null>(null)
    // One attempt per mount: the claim is settled in the database, but a re-run effect would
    // fire a pointless second request on every status flap.
    const importAttempted = useRef(false)

    useEffect(() => {
        if (!doc || !editor || !bound || !synced || !file || !session.data) return
        if (session.data.seeded || importAttempted.current) return

        // Already has content: somebody imported it before this browser connected.
        if (doc.getXmlFragment('default').length > 0) return

        importAttempted.current = true
        let cancelled = false

        void (async () => {
            try {
                // Losing the claim is normal for everyone but the first opener, and means doing
                // nothing: the winner's import arrives over the socket.
                if (!(await claimDocumentImport(session.data!.documentId))) return
                const blob = await fetchDocumentBlob(caseId, resourceId)
                const html = await documentToHtml(blob, file.naam)
                if (cancelled || doc.getXmlFragment('default').length > 0) return
                // `setContent` replaces the whole document, which through Collaboration is a
                // delete of everything followed by an insert. Empty HTML would therefore be a
                // silent wipe rather than a no-op, so an import that produced nothing does nothing.
                if (html.trim() === '') return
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
    }, [doc, editor, bound, synced, file, session.data, caseId, resourceId, t])

    const [isCommitOpen, setCommitOpen] = useState(false)
    const wordInput = useRef<HTMLInputElement>(null)

    const versionOptions: VersionOption[] = [
        {
            id: 'current',
            version: null,
            label:
                latestVersion > 0
                    ? t('caseDetail.editor.versions.current')
                    : t('caseDetail.editor.versions.currentConcept'),
        },
        ...[...versions].reverse().map((row) => ({
            id: `v${row.version}`,
            version: row.version,
            resourceId: row.resourceId,
            label: t(
                row.version === latestVersion
                    ? 'caseDetail.editor.versions.itemLatest'
                    : 'caseDetail.editor.versions.item',
                {versie: versionLabel(row.version)},
            ),
        })),
    ]
    const selectedVersion =
        versionOptions.find((option) => option.version === viewing) ?? versionOptions[0]

    const showVersion = (version: number | null) => {
        // `setSearchParams` pushes, so going back returns to the previous version rather than
        // leaving the document. Nothing about the socket changes either way.
        setSearchParams(version === null ? {} : {versie: String(version)})
    }

    const committed = (version: number) => {
        setCommitOpen(false)
        void queryClient.invalidateQueries({
            queryKey: getListDocumentVersionsQueryKey(session.data?.documentId ?? ''),
        })
        // The tab's `Versie` column and the snapshot's own row both come from this list.
        void queryClient.invalidateQueries({queryKey: getGetCaseDocumentsQueryKey(caseId)})
        addToast({
            kind: 'success',
            title: t('caseDetail.editor.versions.committed', {versie: versionLabel(version)}),
        })
    }

    /**
     * `Word-bestand inlezen`. Replaces the document for everyone immediately — the file picker is
     * the confirmation step, which is why no modal stands in front of it.
     */
    const importWord = (chosen: File | undefined) => {
        if (!chosen || !editor || !writable) return
        setImportError(null)
        documentToHtml(chosen, chosen.name)
            .then((html) => {
                editor.commands.setContent(html)
                addToast({
                    kind: 'success',
                    title: t('caseDetail.editor.importSucceeded', {naam: chosen.name}),
                })
            })
            .catch((err: unknown) => {
                setImportError(err instanceof Error ? err.message : t('caseDetail.editor.importFailed'))
            })
    }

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

    // Closed with 1008: the handshake refused it, or the re-check found this user is no longer
    // on the case. The canvas is removed rather than frozen, so nobody keeps typing into a
    // document that has already stopped receiving what they write.
    if (status === 'denied') {
        return (
            <div className="document-editor">
                <Breadcrumbs crumbs={crumbsTo(caseId, caseDetail.data.naam, t)} />
                <ErrorState
                    title={t('caseDetail.editor.connection.denied')}
                    description={
                        <>
                            {t('caseDetail.errors.deniedBody')}{' '}
                            <Link to={`/dossiers/${caseId}/documenten`}>
                                {t('caseDetail.editor.backToDocuments')}
                            </Link>
                        </>
                    }
                />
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
                        {t(`caseDetail.editor.connection.${connectionKey(status, synced, saveRejected)}`)}
                    </span>
                    <PresenceBar people={peers} />
                </div>

                <div className="document-editor__actions">
                    <Dropdown
                        id="document-version"
                        className="document-editor__versions"
                        size="md"
                        titleText=""
                        label={versionOptions[0].label}
                        items={versionOptions}
                        itemToString={(item: VersionOption | null) => item?.label ?? ''}
                        selectedItem={selectedVersion}
                        onChange={({selectedItem}: {selectedItem?: VersionOption | null}) =>
                            showVersion(selectedItem?.version ?? null)
                        }
                    />

                    {/* Hidden: Carbon's FileUploader is a labelled drop area, and this is one
                        button in a row of buttons. */}
                    <input
                        ref={wordInput}
                        type="file"
                        accept={IMPORTABLE}
                        className="document-editor__file-input"
                        onChange={(event) => {
                            importWord(event.target.files?.[0])
                            // So choosing the same file twice in a row fires onChange twice.
                            event.target.value = ''
                        }}
                    />
                    <Button
                        kind="tertiary"
                        size="md"
                        renderIcon={DocumentImport}
                        disabled={!writable}
                        onClick={() => wordInput.current?.click()}
                    >
                        {t('caseDetail.editor.importWord')}
                    </Button>

                    <Button
                        kind="primary"
                        size="md"
                        renderIcon={Save}
                        disabled={!writable}
                        onClick={() => setCommitOpen(true)}
                    >
                        {t('caseDetail.editor.versions.commit')}
                    </Button>

                    <Button
                        kind="ghost"
                        size="md"
                        className="document-editor__close"
                        as={Link}
                        to={`/dossiers/${caseId}/documenten`}
                    >
                        {t('caseDetail.editor.close')}
                    </Button>
                </div>
            </header>

            <div className="document-editor__body">
                <div className="document-editor__canvas">
                    {showingSnapshot ? (
                        <div className="document-editor__snapshot-bar">
                            <span>
                                {t('caseDetail.editor.versions.viewing', {
                                    versie: versionLabel(viewed.version),
                                    naam: viewed.createdBy,
                                })}
                            </span>
                            <button
                                type="button"
                                className="document-editor__back-to-current"
                                onClick={() => showVersion(null)}
                            >
                                {t('caseDetail.editor.versions.backToCurrent')}
                            </button>
                        </div>
                    ) : (
                        editor && <EditorToolbar editor={editor} disabled={!writable} />
                    )}

                    {showingSnapshot ? (
                        <VersionSnapshotView caseId={caseId} resourceId={viewed.resourceId} />
                    ) : (
                        <div className="document-editor__page">
                            <EditorContent editor={editor} />
                        </div>
                    )}
                </div>

                <CommentPanel
                    // Keyed on the document, so a half-typed remark does not follow the reader
                    // to another file.
                    key={session.data?.documentId ?? 'pending'}
                    documentId={session.data?.documentId}
                    organisations={organisations}
                    revision={commentsRevision}
                />
            </div>

            {/* A line in the status area is too easy to miss for something the user has to act
                on: this text is the only warning that what is on screen is not what is stored. */}
            {saveRejected && (
                <p className="document-editor__error" role="alert">
                    {t('caseDetail.editor.connection.rejectedBody')}
                </p>
            )}

            {importError && (
                <p className="document-editor__error" role="alert">
                    {importError}
                </p>
            )}

            <p className="document-editor__note">{t('caseDetail.editor.note')}</p>

            {isCommitOpen && session.data && (
                <CommitVersionModal
                    documentId={session.data.documentId}
                    nextVersion={latestVersion + 1}
                    // Serialized at submit, not now: the document is still being typed into.
                    getHtml={() => editor?.getHTML() ?? ''}
                    onClose={() => setCommitOpen(false)}
                    onCommitted={committed}
                />
            )}
        </div>
    )
}

/**
 * `connecting` and connected-but-not-synced read the same to a user: not ready.
 *
 * A refused frame outranks all of them. The socket comes straight back up after a 1009 and every
 * other signal says healthy, so reporting the connection would be reporting the wrong thing: what
 * the user needs to know is not that the line is up but that something they wrote is not stored.
 */
function connectionKey(status: string, synced: boolean, saveRejected: boolean): string {
    if (saveRejected) return 'rejected'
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
