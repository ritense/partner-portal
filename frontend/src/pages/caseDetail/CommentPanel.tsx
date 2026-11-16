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
import {useTranslation} from 'react-i18next'
import {useQueryClient} from '@tanstack/react-query'
import {Button, SkeletonText, TextArea} from '@carbon/react'
import {ChevronLeft, ChevronRight, Chat} from '@carbon/react/icons'
import {markCommentsRead, postComment, useComments} from '@/api/comments'
import {getListDocumentCommentsQueryKey} from '@/api/generated'
import {MentionText} from '@/pages/caseDetail/mentionText'
import {versionLabel} from '@/pages/caseDetail/versionLabel'
import {formatDate} from '@/utils/formatDate'

interface CommentPanelProps {
    /** Undefined until the editing session has been opened; the panel skeletons until then. */
    documentId: string | undefined
    /** The case's participating organisations — the only things `@` resolves against. */
    organisations: string[]
    /**
     * Bumped by [useCollaborativeDoc] every time the server says the thread changed. It carries
     * no content: it is a cue to re-read the thread through the ordinary authorized GET.
     */
    revision: number
}

/**
 * `Opmerkingen` — the flat, chronological thread beside the document.
 *
 * Document-level, as the prototype draws it: no highlighted ranges in the text and no visual link
 * between a remark and a paragraph. That is a decision rather than a simplification. An anchored
 * comment has to say what it means after somebody else rewrote the sentence it pointed at, and in
 * a CRDT that question never stops being asked.
 *
 * New comments arrive without a reload because the editor's socket carries a one-byte nudge when
 * anybody posts, and this panel answers it by invalidating its own query. The nudge is not the
 * comment: the socket was authorized when it opened, the GET is authorized on the request, and
 * only the second one is allowed to carry anybody's words.
 *
 * Collapsing is the prototype's chevron and it leaves the editor alone — the canvas simply has
 * more room. The unread badge is what makes a collapsed panel worth having: it is the one place
 * `pp_read_state` is visible, and it counts other people's comments since the last time this
 * reader had the panel open.
 */
export function CommentPanel({documentId, organisations, revision}: CommentPanelProps) {
    const {t} = useTranslation()
    const queryClient = useQueryClient()
    const [isOpen, setOpen] = useState(true)
    const [draft, setDraft] = useState('')
    const [isPosting, setPosting] = useState(false)
    const [error, setError] = useState<string | null>(null)

    const {comments, unreadCount, isLoading} = useComments(documentId)
    const newestId = comments.length > 0 ? comments[comments.length - 1].id : null

    // The nudge. `revision` starts at 0 and nothing has changed at that point, so the first render
    // does not refetch what the query has just fetched.
    useEffect(() => {
        if (!documentId || revision === 0) return
        void queryClient.invalidateQueries({queryKey: getListDocumentCommentsQueryKey(documentId)})
    }, [documentId, revision, queryClient])

    // What this browser has already told the server it has seen. A ref rather than state because
    // it guards the request itself: re-rendering must not re-send it, and the state below is only
    // for what the badge shows.
    const markedUpTo = useRef<string | null>(null)
    const [readUpTo, setReadUpTo] = useState<string | null>(null)

    useEffect(() => {
        if (!isOpen || !documentId || !newestId || markedUpTo.current === newestId) return
        markedUpTo.current = newestId
        markCommentsRead(documentId)
            .then(() => setReadUpTo(newestId))
            // Nothing is shown for this. An unread badge that fails to clear is a cosmetic
            // annoyance; an error about the act of reading would be an interruption.
            .catch(() => {
                markedUpTo.current = null
            })
    }, [isOpen, documentId, newestId])

    // The server's count is a page old the moment this browser marks the thread read, and the
    // query is not refetched for it — so the badge trusts what this session knows it has seen.
    const unread = readUpTo !== null && readUpTo === newestId ? 0 : unreadCount

    const submit = () => {
        const body = draft.trim()
        if (!documentId || !body || isPosting) return
        setPosting(true)
        setError(null)
        postComment(documentId, body)
            .then(() => {
                setDraft('')
                // The author's own panel does not wait for the nudge to come back round: the
                // thread it shows is the one the database holds, re-read here and again when the
                // broadcast arrives. React Query collapses the two.
                void queryClient.invalidateQueries({
                    queryKey: getListDocumentCommentsQueryKey(documentId),
                })
            })
            .catch((err: unknown) => {
                setError(err instanceof Error ? err.message : t('caseDetail.opmerkingen.failed'))
            })
            .finally(() => setPosting(false))
    }

    if (!isOpen) {
        return (
            <aside className="comment-panel comment-panel--collapsed">
                <button
                    type="button"
                    className="comment-panel__toggle"
                    aria-expanded={false}
                    onClick={() => setOpen(true)}
                >
                    <ChevronLeft size={16} />
                    <Chat size={16} />
                    <span className="comment-panel__collapsed-label">
                        {t('caseDetail.opmerkingen.title')}
                    </span>
                    {unread > 0 && <span className="comment-panel__badge">{unread}</span>}
                </button>
            </aside>
        )
    }

    return (
        <aside className="comment-panel">
            <header className="comment-panel__header">
                <h2 className="comment-panel__title">
                    <Chat size={16} />
                    {t('caseDetail.opmerkingen.title')}
                    <span className="comment-panel__count">{comments.length}</span>
                </h2>
                <button
                    type="button"
                    className="comment-panel__toggle"
                    aria-expanded
                    aria-label={t('caseDetail.opmerkingen.collapse')}
                    onClick={() => setOpen(false)}
                >
                    <ChevronRight size={16} />
                </button>
            </header>

            <div className="comment-panel__list">
                {isLoading && <SkeletonText paragraph lineCount={3} />}

                {!isLoading && comments.length === 0 && (
                    <p className="comment-panel__empty">{t('caseDetail.opmerkingen.empty')}</p>
                )}

                {comments.map((comment) => (
                    <article key={comment.id} className="comment-panel__comment">
                        {comment.committedVersion != null && (
                            <p className="comment-panel__version">
                                {t('caseDetail.opmerkingen.atVersion', {
                                    versie: versionLabel(comment.committedVersion),
                                })}
                            </p>
                        )}
                        <p className="comment-panel__meta">
                            <span className="comment-panel__author">{comment.authorLabel}</span>
                            <time dateTime={comment.createdOn}>{formatDate(comment.createdOn)}</time>
                        </p>
                        <p className="comment-panel__body">
                            <MentionText body={comment.body} organisations={organisations} />
                        </p>
                    </article>
                ))}
            </div>

            <div className="comment-panel__compose">
                <TextArea
                    id="comment-draft"
                    labelText={t('caseDetail.opmerkingen.reply')}
                    rows={4}
                    value={draft}
                    disabled={!documentId}
                    onChange={(event: React.ChangeEvent<HTMLTextAreaElement>) =>
                        setDraft(event.target.value)
                    }
                />
                <p className="comment-panel__hint">{t('caseDetail.opmerkingen.mentionHint')}</p>

                {error && (
                    <p className="comment-panel__error" role="alert">
                        {error}
                    </p>
                )}

                <Button
                    kind="primary"
                    size="md"
                    disabled={!documentId || draft.trim().length === 0 || isPosting}
                    onClick={submit}
                >
                    {t('caseDetail.opmerkingen.post')}
                </Button>
            </div>
        </aside>
    )
}
