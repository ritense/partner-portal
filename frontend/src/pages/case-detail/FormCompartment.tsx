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
import {useEffect, useMemo, useRef} from 'react'
import {useTranslation} from 'react-i18next'
import {Chat} from '@carbon/react/icons'
import * as Y from 'yjs'
import {claimDocumentImport} from '@/api/documentSession'
import {markReady, withdrawReady} from '@/api/forms'
import type {FormCompartmentDto} from '@/api/generated/models/formCompartmentDto'
import type {FormVeldDto} from '@/api/generated/models/formVeldDto'
import {baselineOf} from '@/pages/case-detail/baseline'
import {FilesField} from '@/pages/case-detail/FilesField'
import {FormField} from '@/pages/case-detail/FormField'
import {RowsField} from '@/pages/case-detail/RowsField'
import {SectionReadyPanel} from '@/pages/case-detail/SectionReadyPanel'
import type {CollabUser} from '@/pages/case-detail/useCollaborativeDoc'
import {useCollaborativeForm} from '@/pages/case-detail/useCollaborativeForm'

interface FormCompartmentProps {
    caseId: string
    formKey: string
    compartment: FormCompartmentDto
    me: CollabUser | undefined
    /** Whether the one comment panel beside the form is currently showing this room's thread. */
    discussing: boolean
    onChanged: () => void
    onDiscuss: (key: string) => void
    onRoom: (key: string, room: {doc: Y.Doc; values: Y.Map<unknown>} | undefined) => void
}

/** Nothing is writable before `synced`: Yjs merges the replay rather than replacing it. */
export function FormCompartment({
    caseId,
    formKey,
    compartment,
    me,
    discussing,
    onChanged,
    onDiscuss,
    onRoom,
}: FormCompartmentProps) {
    const {t} = useTranslation()
    const {values, doc, status, synced, peers, focus} = useCollaborativeForm(
        compartment.roomId,
        me,
        onChanged,
    )

    const writable = synced && status === 'connected' && compartment.access === 'write'

    useSeed(compartment, values, synced, writable)

    useEffect(() => {
        if (!doc || !values) return
        onRoom(compartment.key, {doc, values})
        return () => onRoom(compartment.key, undefined)
    }, [compartment.key, doc, values, onRoom])

    // Until a writer has seeded the room there is nothing in it to show, and a compartment this
    // reader may not write is one they may have to wait on. The values are already theirs to see.
    const stored = useMemo(() => {
        try {
            return JSON.parse(compartment.waarden) as Record<string, unknown>
        } catch {
            return {}
        }
    }, [compartment.waarden])

    useClearReadyOnEdit(caseId, formKey, compartment, values, writable, onChanged)

    return (
        <section
            className={discussing ? 'form-compartment form-compartment--discussing' : 'form-compartment'}
            // Any field, not just the button: a reader who lands in a section is reading that one.
            onFocusCapture={(event) => {
                const tag = (event.target as HTMLElement).tagName
                if (tag === 'INPUT' || tag === 'TEXTAREA') onDiscuss(compartment.key)
            }}
        >
            <header className="form-compartment__header">
                <h3>{compartment.titel}</h3>
                <span className="form-compartment__status" role="status">
                    {compartment.access === 'read'
                        ? t('caseDetail.risicoduiding.readOnly')
                        : t(`caseDetail.risicoduiding.connection.${connectionKey(status, synced)}`)}
                </span>
                <button
                    type="button"
                    className="form-compartment__discuss"
                    aria-pressed={discussing}
                    onClick={() => onDiscuss(compartment.key)}
                >
                    <Chat size={16} />
                    {t('caseDetail.opmerkingen.title')}
                    {compartment.opmerkingen > 0 && (
                        <span
                            className={
                                compartment.ongelezen > 0
                                    ? 'form-compartment__count form-compartment__count--unread'
                                    : 'form-compartment__count'
                            }
                        >
                            {compartment.opmerkingen}
                        </span>
                    )}
                </button>
            </header>

            <div className="form-compartment__fields">
                {values &&
                    compartment.velden.map((veld) => {
                        if (veld.veldType === 'rijen') {
                            return (
                                <RowsField
                                    key={veld.key}
                                    veld={veld}
                                    values={values}
                                    readOnly={!writable}
                                />
                            )
                        }
                        if (veld.veldType === 'bestanden') {
                            return (
                                <FilesField
                                    key={veld.key}
                                    caseId={caseId}
                                    formKey={formKey}
                                    compartmentKey={compartment.key}
                                    veld={veld}
                                    values={values}
                                    fallback={stored[veld.key]}
                                    readOnly={!writable}
                                />
                            )
                        }
                        return (
                            <FormField
                                key={veld.key}
                                veld={veld}
                                values={values}
                                fallback={stored[veld.key]}
                                readOnly={!writable}
                                peers={peers}
                                onFocus={focus}
                            />
                        )
                    })}
            </div>

            {compartment.access === 'write' && values && (
                <SectionReadyPanel
                    compartment={compartment}
                    disabled={!writable}
                    onMark={async () => {
                        await markReady(
                            caseId,
                            formKey,
                            compartment.key,
                            JSON.stringify(values.toJSON()),
                            baselineOf(doc),
                        )
                        onChanged()
                    }}
                    onWithdraw={async () => {
                        await withdrawReady(caseId, formKey, compartment.key)
                        onChanged()
                    }}
                />
            )}
        </section>
    )
}

/** "Gereed" must never outlive the values it was asserted over. Debounced; the server is idempotent. */
function useClearReadyOnEdit(
    caseId: string,
    formKey: string,
    compartment: FormCompartmentDto,
    values: Y.Map<unknown> | undefined,
    writable: boolean,
    onChanged: () => void,
) {
    useEffect(() => {
        if (!values || !writable || !compartment.readyOn) return

        let timer: ReturnType<typeof setTimeout> | undefined
        // Local transactions only: the writer who made the edit clears the flag for everyone.
        const onEdit = (_events: unknown, transaction: Y.Transaction) => {
            if (!transaction.local || timer) return
            timer = setTimeout(() => {
                void withdrawReady(caseId, formKey, compartment.key).then(onChanged)
            }, CLEAR_READY_DELAY_MS)
        }

        values.observeDeep(onEdit)
        return () => {
            values.unobserveDeep(onEdit)
            if (timer) clearTimeout(timer)
        }
    }, [caseId, formKey, compartment, values, writable, onChanged])
}

/**
 * The map is checked as well as the claim: the claim is a lease that can be retaken, and Yjs
 * merges rather than replaces, so a second seed would leave every value in there twice.
 */
function useSeed(
    compartment: FormCompartmentDto,
    values: Y.Map<unknown> | undefined,
    synced: boolean,
    writable: boolean,
) {
    // One attempt per mount, so a status flap does not re-run the claim.
    const attempted = useRef(false)

    useEffect(() => {
        if (!values || !synced || !writable || compartment.seeded || attempted.current) return
        if (values.size > 0) return

        attempted.current = true
        let cancelled = false

        void (async () => {
            if (!(await claimDocumentImport(compartment.roomId))) return
            if (cancelled || values.size > 0) return

            const waarden = JSON.parse(compartment.waarden) as Record<string, unknown>
            values.doc?.transact(() => {
                compartment.velden.forEach((veld) => {
                    values.set(veld.key, seedValue(veld, waarden[veld.key]))
                })
            })
        })()

        return () => {
            cancelled = true
        }
    }, [compartment, values, synced, writable])

    useLateFields(compartment, values, synced, writable)
}

/**
 * A field added to the form after this room was seeded has no entry in the shared map, and the
 * seed above runs only for an empty room. A text field survives that — writing it creates the
 * entry — but a `rijen` or `bestanden` field has no array to write into, so it would draw as
 * permanently empty until the case was reset. The first writer to arrive fills the gap.
 *
 * Only genuinely absent keys: a writer who emptied a field leaves an empty array behind, not a
 * missing one, so nothing here undoes a deletion.
 */
function useLateFields(
    compartment: FormCompartmentDto,
    values: Y.Map<unknown> | undefined,
    synced: boolean,
    writable: boolean,
) {
    useEffect(() => {
        if (!values || !synced || !writable || values.size === 0) return

        const missing = compartment.velden.filter((veld) => !values.has(veld.key))
        if (missing.length === 0) return

        const waarden = JSON.parse(compartment.waarden) as Record<string, unknown>
        values.doc?.transact(() => {
            missing.forEach((veld) => {
                if (!values.has(veld.key)) values.set(veld.key, seedValue(veld, waarden[veld.key]))
            })
        })
    }, [compartment, values, synced, writable])
}

/** A one-liner stays a plain string, where last-write-wins is the honest behaviour. */
function seedValue(veld: FormVeldDto, value: unknown): unknown {
    // Plain objects in a sequence: a file is added or removed, never edited in place, and two
    // writers attaching at once should end with two files rather than one of them winning.
    if (veld.veldType === 'bestanden') {
        const files = new Y.Array<Record<string, unknown>>()
        files.push((Array.isArray(value) ? (value as Record<string, unknown>[]) : []).map((file) => ({...file})))
        return files
    }

    if (veld.veldType === 'rijen') {
        const rows = new Y.Array<Y.Map<unknown>>()
        rows.push(
            (Array.isArray(value) ? (value as Record<string, unknown>[]) : []).map((row) => {
                const entry = new Y.Map<unknown>()
                veld.kolommen.forEach((kolom) => entry.set(kolom.key, new Y.Text(String(row[kolom.key] ?? ''))))
                return entry
            }),
        )
        return rows
    }

    const text = typeof value === 'string' ? value : ''
    return veld.veldType === 'textarea' ? new Y.Text(text) : text
}

const CLEAR_READY_DELAY_MS = 1000

function connectionKey(status: string, synced: boolean): string {
    if (status === 'denied') return 'denied'
    if (status === 'disconnected') return 'disconnected'
    return synced && status === 'connected' ? 'saved' : 'connecting'
}
