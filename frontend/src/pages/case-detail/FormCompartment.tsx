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
import {useEffect, useRef} from 'react'
import {useTranslation} from 'react-i18next'
import * as Y from 'yjs'
import {claimDocumentImport} from '@/api/documentSession'
import type {FormCompartmentDto} from '@/api/generated/models/formCompartmentDto'
import type {FormVeldDto} from '@/api/generated/models/formVeldDto'
import {FormField} from '@/pages/case-detail/FormField'
import {RowsField} from '@/pages/case-detail/RowsField'
import type {CollabUser} from '@/pages/case-detail/useCollaborativeDoc'
import {useCollaborativeForm} from '@/pages/case-detail/useCollaborativeForm'

interface FormCompartmentProps {
    compartment: FormCompartmentDto
    me: CollabUser | undefined
}

/**
 * Nothing is typed into until the server has answered syncStep1: writing into a not-yet-synced
 * document writes into an empty one, and the replay merges rather than replaces, so the sentence
 * would land inside whatever the room already held.
 */
export function FormCompartment({compartment, me}: FormCompartmentProps) {
    const {t} = useTranslation()
    const {values, status, synced, peers, focus} = useCollaborativeForm(compartment.roomId, me)

    useSeed(compartment, values, synced)

    const writable = synced && status === 'connected' && compartment.access === 'write'

    return (
        <section className="form-compartment">
            <header className="form-compartment__header">
                <h3>{compartment.titel}</h3>
                <span className="form-compartment__status" role="status">
                    {compartment.access === 'read'
                        ? t('caseDetail.risicoduiding.readOnly')
                        : t(`caseDetail.risicoduiding.connection.${connectionKey(status, synced)}`)}
                </span>
            </header>

            <div className="form-compartment__fields">
                {values &&
                    compartment.velden.map((veld) =>
                        veld.veldType === 'rijen' ? (
                            <RowsField
                                key={veld.key}
                                veld={veld}
                                values={values}
                                readOnly={!writable}
                            />
                        ) : (
                            <FormField
                                key={veld.key}
                                veld={veld}
                                values={values}
                                readOnly={!writable}
                                peers={peers}
                                onFocus={focus}
                            />
                        ),
                    )}
            </div>
        </section>
    )
}

/**
 * Writes the starting values in once, by whichever browser wins the claim; the losers receive the
 * winner's values over the socket like any other edit. The map is checked as well as the claim,
 * because the claim is a lease that can be retaken and Yjs merges rather than replaces — a second
 * write would leave the compartment holding its values twice, permanently.
 */
function useSeed(
    compartment: FormCompartmentDto,
    values: Y.Map<unknown> | undefined,
    synced: boolean,
) {
    // One attempt per mount: the claim is settled in the database, but a re-run effect would fire
    // a pointless second request on every status flap.
    const attempted = useRef(false)

    useEffect(() => {
        if (!values || !synced || compartment.seeded || attempted.current) return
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
    }, [compartment, values, synced])
}

/**
 * A field's starting value as the shared type it is edited through: `Y.Text` for prose so two
 * people in one paragraph merge, a `Y.Array` of `Y.Map` for a repeating table, and a plain string
 * for a one-liner, where last-write-wins is the honest behaviour.
 */
function seedValue(veld: FormVeldDto, value: unknown): unknown {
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

// `connecting` and connected-but-not-synced read the same to a user: not ready.
function connectionKey(status: string, synced: boolean): string {
    if (status === 'denied') return 'denied'
    if (status === 'disconnected') return 'disconnected'
    return synced && status === 'connected' ? 'saved' : 'connecting'
}
