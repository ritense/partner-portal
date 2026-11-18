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
import {Link, useLocation, useParams} from 'react-router-dom'
import {useTranslation} from 'react-i18next'
import {Button, InlineNotification, SkeletonText, Tag} from '@carbon/react'
import {ArrowLeft} from '@carbon/react/icons'
import {useClaimTaskAction, useTaskDetail} from '@/api/tasks'
import {useToast} from '@/contexts/ToastContext'
import {EmptyState} from '@/components/EmptyState'
import {ErrorState} from '@/components/ErrorState'
import {backLink} from '@/pages/taken/backLink'
import {TaskForm} from '@/pages/taken/TaskForm'
import {parseTaskForm} from '@/pages/taken/taskFormDefinition'
import {taskStatus} from '@/pages/taken/taskStatus'
import {formatDate} from '@/utils/formatDate'

/**
 * One task: what is asked, of whom, by when, and its Valtimo form. Valtimo's answer decides
 * everything here — `readOnly` is the backend's, from whether the task is the caller's.
 */
export function TaskDetailPage() {
    const {t} = useTranslation()
    const {taskId = ''} = useParams()
    const location = useLocation()
    const {data, isLoading, notFound, error} = useTaskDetail(taskId)
    const {addToast} = useToast()
    const claim = useClaimTaskAction(taskId, data?.task.dossier.id)

    const origin = backLink(location.state)
    const back = (
        <Link to={origin.to} state={origin.state} className="taken-detail__back">
            <ArrowLeft size={16} />
            {t(origin.labelKey)}
        </Link>
    )

    if (notFound) {
        return (
            <div className="taken-detail">
                {back}
                <EmptyState title={t('taken.detail.notFound')} />
            </div>
        )
    }
    if (isLoading) {
        return (
            <div className="taken-detail">
                {back}
                <SkeletonText heading width="50%" />
                <SkeletonText paragraph lineCount={4} />
            </div>
        )
    }
    if (error || !data) {
        return (
            <div className="taken-detail">
                {back}
                <ErrorState title={t('taken.detail.error')} />
            </div>
        )
    }

    const {task} = data
    const {key, tagType} = taskStatus(task)
    const meta = [
        task.uiterlijk && t('taken.detail.uiterlijk', {datum: formatDate(task.uiterlijk)}),
        task.voor && t('taken.detail.voor', {voor: task.voor}),
        task.assignee && t('taken.opgepaktDoor', {naam: task.assignee}),
    ].filter(Boolean)
    const definition = data.formDefinition ?? null
    const formUsable = definition !== null && parseTaskForm(definition) !== null
    const claimErrorKey = claimError(claim.error)

    const onClaim = () => {
        claim.mutate(
            {taskId},
            {onSuccess: () => addToast({kind: 'success', title: t('taken.detail.claimed')})},
        )
    }

    return (
        <div className="taken-detail">
            {back}
            <div className="taken-detail__title">
                <h1>{task.naam}</h1>
                <Tag type={tagType} size="sm">
                    {t(`taken.status.${key}`)}
                </Tag>
            </div>
            {meta.length > 0 && <p className="taken-detail__meta">{meta.join(' · ')}</p>}
            {task.beschrijving && (
                <p className="taken-detail__description">{task.beschrijving}</p>
            )}
            {task.canClaim && (
                <div className="taken-detail__actions">
                    <Button size="md" onClick={onClaim} disabled={claim.isPending}>
                        {t(claim.isPending ? 'taken.detail.claiming' : 'taken.detail.claim')}
                    </Button>
                </div>
            )}
            {claimErrorKey && (
                <InlineNotification
                    kind="error"
                    lowContrast
                    hideCloseButton
                    title={t(claimErrorKey)}
                    className="taken-detail__notification"
                />
            )}
            <div className="taken-detail__card">
                {formUsable ? (
                    <TaskForm definition={definition!} readOnly={data.readOnly} />
                ) : (
                    <ErrorState title={t('taken.detail.formError')} />
                )}
            </div>
        </div>
    )
}

function claimError(error: unknown) {
    if (!error) return null
    const status = (error as {status?: number}).status
    if (status === 409) return 'taken.detail.claimConflict'
    if (status === 403) return 'taken.detail.claimForbidden'
    return 'taken.detail.claimFailed'
}
