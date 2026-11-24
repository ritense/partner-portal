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
import {useCallback, useMemo, useRef, useState} from 'react'
import {useTranslation} from 'react-i18next'
import {SkeletonText} from '@carbon/react'
import {useQueryClient} from '@tanstack/react-query'
import * as Y from 'yjs'
import {useCaseDetail} from '@/api/cases'
import {useCurrentUser} from '@/api/currentUser'
import {getGetCaseQueryKey} from '@/api/generated'
import {finaliseCaseForm, useCaseForm, useRefreshCaseForm} from '@/api/forms'
import {EmptyState} from '@/components/EmptyState'
import {ErrorState} from '@/components/ErrorState'
import {baselineOf} from '@/pages/case-detail/baseline'
import {CommentPanel} from '@/pages/case-detail/CommentPanel'
import {FinaliseFormPanel} from '@/pages/case-detail/FinaliseFormPanel'
import {FormCompartment} from '@/pages/case-detail/FormCompartment'
import {LockedCompartment} from '@/pages/case-detail/LockedCompartment'
import {presenceColour} from '@/pages/case-detail/presenceColour'
import type {CollabUser} from '@/pages/case-detail/useCollaborativeDoc'
import {formatDate} from '@/utils/formatDate'

interface RoomState {
    doc: Y.Doc
    values: Y.Map<unknown>
}

interface FormTabPanelProps {
    caseId: string
    formKey: string
    title: string
}

export function FormTabPanel({caseId, formKey, title}: FormTabPanelProps) {
    const {t} = useTranslation()
    const form = useCaseForm(caseId, formKey)
    const refreshForm = useRefreshCaseForm(caseId, formKey)
    const queryClient = useQueryClient()
    const caseDetail = useCaseDetail(caseId)

    const {user} = useCurrentUser()
    const me = useMemo<CollabUser | undefined>(
        () =>
            user
                ? {username: user.username, name: user.displayName, colour: presenceColour(user.username)}
                : undefined,
        [user],
    )

    const organisations = useMemo(
        () => [...new Set((caseDetail.data?.participants ?? []).map((p) => p.organisation))],
        [caseDetail.data],
    )

    // One counter for every room: a nudge says only that something changed.
    const [revision, setRevision] = useState(0)
    const refresh = useCallback(() => {
        refreshForm()
        setRevision((previous) => previous + 1)
    }, [refreshForm])

    const [discussing, setDiscussing] = useState<string>()

    // A ref rather than state: a room arriving must not re-render the compartments and drop a doc.
    const rooms = useRef(new Map<string, RoomState>())
    const register = useCallback((key: string, room: RoomState | undefined) => {
        if (room) rooms.current.set(key, room)
        else rooms.current.delete(key)
    }, [])

    const finalise = useCallback(async () => {
        const compartments = [...rooms.current.entries()].map(([key, {doc, values}]) => ({
            key,
            waarden: JSON.stringify(values.toJSON()),
            baseline: baselineOf(doc),
        }))
        await finaliseCaseForm(caseId, formKey, compartments)
        refresh()
        // Vaststellen completes the form's tasks, which removes this tab from the case.
        void queryClient.invalidateQueries({queryKey: getGetCaseQueryKey(caseId)})
    }, [caseId, formKey, refresh, queryClient])

    if (form.error && !form.notFound) {
        return (
            <ErrorState
                title={t('caseDetail.risicoduiding.errorTitle')}
                description={t('caseDetail.errors.loadBody')}
            />
        )
    }

    if (form.notFound) {
        return <EmptyState title={t('caseDetail.risicoduiding.gone')} />
    }

    if (form.isLoading || !form.data) {
        return <SkeletonText paragraph lineCount={6} />
    }

    if (form.data.compartments.length === 0) {
        return <EmptyState title={t('caseDetail.risicoduiding.empty')} />
    }

    const joined = form.data.compartments.filter((compartment) => compartment.access !== 'none')
    const active = joined.find((compartment) => compartment.key === discussing) ?? joined[0]

    return (
        <div className="form-tab">
            <div className="form-tab__heading">
                <h2>{title}</h2>
            </div>

            {form.data.finalisedOn && (
                <p className="form-tab__finalised" role="status">
                    {form.data.finalisedDoor
                        ? t('caseDetail.risicoduiding.finalise.banner', {
                            door: form.data.finalisedDoor,
                            datum: formatDate(form.data.finalisedOn),
                        })
                        : t('caseDetail.risicoduiding.finalise.bannerUnknown', {
                            datum: formatDate(form.data.finalisedOn),
                        })}
                </p>
            )}

            <div className="form-tab__body">
                <div className="form-tab__compartments">
                    {form.data.compartments.map((compartment) =>
                        // Two components, not one branching inside: a hook cannot be skipped, and
                        // the claim rests on this browser never opening that compartment's socket.
                        compartment.access === 'none' ? (
                            <LockedCompartment key={compartment.roomId} compartment={compartment} />
                        ) : (
                            <FormCompartment
                                key={compartment.roomId}
                                caseId={caseId}
                                formKey={formKey}
                                compartment={compartment}
                                me={me}
                                discussing={compartment.key === active?.key}
                                onChanged={refresh}
                                onDiscuss={setDiscussing}
                                onRoom={register}
                            />
                        ),
                    )}

                    {form.data.mayFinalise && (
                        <FinaliseFormPanel form={form.data} title={title} onFinalise={finalise} />
                    )}

                    <p className="form-tab__note">{t('caseDetail.risicoduiding.note')}</p>
                </div>

                {active && (
                    <CommentPanel
                        // Keyed on the room, so a half-typed remark does not follow the reader to
                        // another compartment — where a different audience would read it.
                        key={active.roomId}
                        roomId={active.roomId}
                        organisations={organisations}
                        revision={revision}
                        scope={active.titel}
                        onRead={refreshForm}
                    />
                )}
            </div>
        </div>
    )
}
