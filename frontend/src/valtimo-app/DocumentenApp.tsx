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
import {useEffect, useRef, useState} from 'react'
import {Button, InlineNotification, SkeletonText, Tag} from '@carbon/react'
import {ArrowLeft, Edit, Save, View} from '@carbon/react/icons'
import {EditorContent, useEditor} from '@tiptap/react'
import StarterKit from '@tiptap/starter-kit'
import Collaboration from '@tiptap/extension-collaboration'
import {EditorToolbar} from '@/pages/case-detail/EditorToolbar'
import {documentToHtml} from '@/pages/case-detail/importDocument'
import type {AppDocument, OpenedDocument} from './api'
import {AppError, base64ToBytes, get, post} from './api'
import {usePolledDoc} from './usePolledDoc'

type Screen = {kind: 'list'} | {kind: 'edit'; document: AppDocument} | {kind: 'preview'; document: AppDocument}

/**
 * The Documenten tab in Valtimo: the case's files, a PDF preview of any of them, and the
 * portal's own editor for the editable ones. What is typed here appears in the portal and the
 * other way round, because both ends write into the same document log.
 */
export function DocumentenApp() {
    const [screen, setScreen] = useState<Screen>({kind: 'list'})
    if (screen.kind === 'edit') return <EditorScreen document={screen.document} onBack={() => setScreen({kind: 'list'})} />
    if (screen.kind === 'preview') return <PreviewScreen document={screen.document} onBack={() => setScreen({kind: 'list'})} />
    return (
        <DocumentList
            onOpen={(document) => setScreen({kind: document.bewerkbaar ? 'edit' : 'preview', document})}
            onPreview={(document) => setScreen({kind: 'preview', document})}
        />
    )
}

function DocumentList({onOpen, onPreview}: {onOpen: (d: AppDocument) => void; onPreview: (d: AppDocument) => void}) {
    const [documents, setDocuments] = useState<AppDocument[]>()
    const [error, setError] = useState<string>()

    useEffect(() => {
        get<{documenten: AppDocument[]}>('/documenten')
            .then((answer) => setDocuments(answer.documenten))
            .catch((e: unknown) => setError(e instanceof Error ? e.message : 'De documenten konden niet worden opgehaald.'))
    }, [])

    if (error) return <InlineNotification kind="error" title="Documenten" subtitle={error} hideCloseButton lowContrast />
    if (!documents) return <SkeletonText paragraph lineCount={4} />

    return (
        <div className="valtimo-app">
            <p className="valtimo-app__intro">
                Klik op een document om het te openen. Bewerkbare documenten bewerkt u hier samen met de partijen in het
                partnerportaal; elke wijziging is direct voor iedereen zichtbaar.
            </p>
            {documents.length === 0 ? (
                <p>Er zijn nog geen documenten bij dit dossier.</p>
            ) : (
                <table className="valtimo-app__table">
                    <thead>
                        <tr>
                            <th>Naam</th>
                            <th>Status</th>
                            <th>Toegevoegd</th>
                            <th aria-label="Acties" />
                        </tr>
                    </thead>
                    <tbody>
                        {documents.map((document) => (
                            <tr key={document.resourceId} onClick={() => onOpen(document)}>
                                <td className="valtimo-app__name">{document.naam}</td>
                                <td>
                                    <Tag type={document.bewerkbaar ? 'green' : 'gray'} size="sm">
                                        {document.bewerkbaar ? 'Samen bewerken' : 'Alleen lezen'}
                                    </Tag>
                                </td>
                                <td>{formatDate(document.datum)}</td>
                                <td className="valtimo-app__actions" onClick={(e) => e.stopPropagation()}>
                                    {document.bewerkbaar && (
                                        <Button kind="ghost" size="sm" renderIcon={Edit} onClick={() => onOpen(document)}>
                                            Bewerken
                                        </Button>
                                    )}
                                    <Button kind="ghost" size="sm" renderIcon={View} onClick={() => onPreview(document)}>
                                        Bekijken als PDF
                                    </Button>
                                </td>
                            </tr>
                        ))}
                    </tbody>
                </table>
            )}
        </div>
    )
}

function EditorScreen({document, onBack}: {document: AppDocument; onBack: () => void}) {
    const [opened, setOpened] = useState<OpenedDocument>()
    const [error, setError] = useState<string>()
    const [committing, setCommitting] = useState(false)
    const [notice, setNotice] = useState<string>()

    useEffect(() => {
        post<OpenedDocument>(`/documenten/${document.resourceId}/openen`)
            .then(setOpened)
            .catch((e: unknown) => setError(e instanceof Error ? e.message : 'Het document kon niet worden geopend.'))
    }, [document.resourceId])

    const {doc, status, synced} = usePolledDoc(opened?.roomId)
    const writable = Boolean(doc) && synced && status === 'connected'

    // Gated on the doc, like the portal's editor: a rebuild of a bound editor would write an
    // empty document into the shared one.
    const editor = useEditor(
        {
            extensions: [StarterKit.configure({undoRedo: false}), ...(doc ? [Collaboration.configure({document: doc})] : [])],
            editable: false,
            editorProps: {attributes: {class: 'document-editor__content'}},
        },
        [doc],
    )

    useEffect(() => {
        editor?.setEditable(writable)
    }, [editor, writable])

    // The portal's import: whoever opens an empty document first imports the stored file.
    const importAttempted = useRef(false)
    useEffect(() => {
        if (!doc || !editor || !synced || !opened || opened.seeded || importAttempted.current) return
        if (doc.getXmlFragment('default').length > 0) return
        importAttempted.current = true
        void (async () => {
            try {
                const claim = await post<{claimed: boolean}>(`/kamers/${opened.roomId}/importeren`)
                if (!claim.claimed) return
                const file = await get<{naam: string; inhoud: string}>(`/documenten/${document.resourceId}/inhoud`)
                const html = await documentToHtml(new Blob([base64ToBytes(file.inhoud) as BlobPart]), file.naam)
                if (html.trim() === '' || doc.getXmlFragment('default').length > 0) return
                editor.commands.setContent(html)
            } catch (e: unknown) {
                setError(e instanceof Error ? e.message : 'Het document kon niet worden ingelezen.')
            }
        })()
    }, [doc, editor, synced, opened, document.resourceId])

    const commit = async () => {
        if (!editor || !opened) return
        setCommitting(true)
        setNotice(undefined)
        try {
            const answer = await post<{versie: number}>(`/kamers/${opened.roomId}/versies`, {html: editor.getHTML()})
            setNotice(`Versie ${answer.versie} is vastgelegd op het dossier, als HTML en als PDF/A.`)
        } catch (e: unknown) {
            setError(e instanceof AppError ? e.message : 'De versie kon niet worden vastgelegd.')
        } finally {
            setCommitting(false)
        }
    }

    return (
        <div className="valtimo-app document-editor">
            <div className="valtimo-app__header">
                <Button kind="ghost" size="sm" renderIcon={ArrowLeft} onClick={onBack}>
                    Documenten
                </Button>
                <h2 className="valtimo-app__title">{document.naam}</h2>
                <Tag type={status === 'connected' ? 'green' : status === 'denied' ? 'red' : 'gray'} size="sm">
                    {statusLabel(status, synced)}
                </Tag>
                <Button kind="primary" size="sm" renderIcon={Save} disabled={!writable || committing} onClick={() => void commit()}>
                    Versie vastleggen
                </Button>
            </div>
            {error && <InlineNotification kind="error" title="Documenten" subtitle={error} lowContrast onClose={() => setError(undefined)} />}
            {notice && <InlineNotification kind="success" title="Vastgelegd" subtitle={notice} lowContrast onClose={() => setNotice(undefined)} />}
            {editor ? (
                <div className="valtimo-app__editor">
                    <EditorToolbar editor={editor} disabled={!writable} />
                    <EditorContent editor={editor} />
                </div>
            ) : (
                <SkeletonText paragraph lineCount={8} />
            )}
        </div>
    )
}

function PreviewScreen({document, onBack}: {document: AppDocument; onBack: () => void}) {
    const [url, setUrl] = useState<string>()
    const [error, setError] = useState<string>()

    useEffect(() => {
        let objectUrl: string | undefined
        get<{pdf: string}>(`/documenten/${document.resourceId}/voorbeeld`)
            .then((answer) => {
                objectUrl = URL.createObjectURL(new Blob([base64ToBytes(answer.pdf) as BlobPart], {type: 'application/pdf'}))
                setUrl(objectUrl)
            })
            .catch((e: unknown) => setError(e instanceof Error ? e.message : 'Het voorbeeld kon niet worden gemaakt.'))
        return () => {
            if (objectUrl) URL.revokeObjectURL(objectUrl)
        }
    }, [document.resourceId])

    return (
        <div className="valtimo-app">
            <div className="valtimo-app__header">
                <Button kind="ghost" size="sm" renderIcon={ArrowLeft} onClick={onBack}>
                    Documenten
                </Button>
                <h2 className="valtimo-app__title">{document.naam}</h2>
            </div>
            {error && <InlineNotification kind="error" title="Voorbeeld" subtitle={error} hideCloseButton lowContrast />}
            {!error && !url && <SkeletonText paragraph lineCount={6} />}
            {url && <iframe className="valtimo-app__preview" src={url} title={`Voorbeeld van ${document.naam}`} />}
        </div>
    )
}

function statusLabel(status: string, synced: boolean): string {
    if (status === 'denied') return 'Geen toegang'
    if (status === 'offline') return 'Verbinding verbroken'
    if (status === 'connected' && synced) return 'Opgeslagen'
    return 'Verbinden…'
}

function formatDate(value?: string): string {
    if (!value) return ''
    const date = new Date(value)
    return Number.isNaN(date.getTime()) ? value : date.toLocaleDateString('nl-NL', {day: '2-digit', month: '2-digit', year: 'numeric'})
}
