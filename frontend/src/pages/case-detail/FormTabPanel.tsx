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
import {useMemo} from 'react'
import {useTranslation} from 'react-i18next'
import {SkeletonText} from '@carbon/react'
import {useCurrentUser} from '@/api/currentUser'
import {useCaseForm, useRefreshCaseForm} from '@/api/forms'
import {EmptyState} from '@/components/EmptyState'
import {ErrorState} from '@/components/ErrorState'
import {FormCompartment} from '@/pages/case-detail/FormCompartment'
import {LockedCompartment} from '@/pages/case-detail/LockedCompartment'
import {presenceColour} from '@/pages/case-detail/presenceColour'
import type {CollabUser} from '@/pages/case-detail/useCollaborativeDoc'

interface FormTabPanelProps {
    caseId: string
}

/**
 * One form, assembled from compartments. Each compartment is its own room with its own socket,
 * which is what makes field-level access control real rather than cosmetic: a compartment a
 * partner may not see is one their browser never joins, so its values are not hidden in the page
 * but absent from it.
 */
export function FormTabPanel({caseId}: FormTabPanelProps) {
    const {t} = useTranslation()
    const form = useCaseForm(caseId)
    const refresh = useRefreshCaseForm(caseId)

    // Memoized because the compartments announce it from an effect: a fresh object each render
    // would re-announce the local user to every room each render.
    const {user} = useCurrentUser()
    const me = useMemo<CollabUser | undefined>(
        () =>
            user
                ? {username: user.username, name: user.displayName, colour: presenceColour(user.username)}
                : undefined,
        [user],
    )

    if (form.error && !form.notFound) {
        return (
            <ErrorState
                title={t('caseDetail.risicoduiding.errorTitle')}
                description={t('caseDetail.errors.loadBody')}
            />
        )
    }

    if (form.isLoading || !form.data) {
        return <SkeletonText paragraph lineCount={6} />
    }

    if (form.data.compartments.length === 0) {
        return <EmptyState title={t('caseDetail.risicoduiding.empty')} />
    }

    return (
        <div className="form-tab">
            <div className="form-tab__heading">
                <h2>{t('caseDetail.risicoduiding.title')}</h2>
            </div>

            {form.data.compartments.map((compartment) =>
                // Two components rather than one branching inside: a hook cannot be skipped, and
                // the whole claim rests on this browser never opening that compartment's socket.
                compartment.access === 'none' ? (
                    <LockedCompartment key={compartment.roomId} compartment={compartment} />
                ) : (
                    <FormCompartment
                        key={compartment.roomId}
                        caseId={caseId}
                        compartment={compartment}
                        me={me}
                        onChanged={refresh}
                    />
                ),
            )}

            <p className="form-tab__note">{t('caseDetail.risicoduiding.note')}</p>
        </div>
    )
}
