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
import {Link, useLocation, useNavigate, useParams} from 'react-router-dom'
import type {Webform} from '@formio/js'
import {useTranslation} from 'react-i18next'
import {ActionableNotification, Button, InlineNotification, SkeletonText, Tag} from '@carbon/react'
import {ArrowLeft} from '@carbon/react/icons'
import {useClaimTaskAction, useSubmitTaskAction, useTaskDetail} from '@/api/tasks'
import {useToast} from '@/contexts/ToastContext'
import {EmptyState} from '@/components/EmptyState'
import {ErrorState} from '@/components/ErrorState'
import {backLink} from '@/pages/taken/backLink'
import {TaskForm} from '@/pages/taken/TaskForm'
import {createTaskFileService} from '@/pages/taken/taskFileService'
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
    const submit = useSubmitTaskAction(taskId, data?.task.dossier.id)
    const navigate = useNavigate()
    const formRef = useRef<Webform | null>(null)
    const onFormReady = useCallback((form: Webform) => {
        formRef.current = form
        // FormIO hands a failed upload to this event as a rejected promise; the row shows it.
        form.on('fileUploadingEnd', (result: Promise<unknown>) => result.catch(() => undefined))
    }, [])
    const [validating, setValidating] = useState(false)
    const [pendingUploads, setPendingUploads] = useState(0)
    const fileService = useMemo(
        () => createTaskFileService(taskId, t, setPendingUploads),
        [taskId, t],
    )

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
    const submitErrorKey = submitError(submit.error)
    const uploading = pendingUploads > 0
    const busy = validating || submit.isPending || uploading
    let completeLabel = 'taken.detail.complete'
    if (busy) completeLabel = 'taken.detail.completing'
    if (uploading) completeLabel = 'taken.detail.uploading'
    const goBack = () => navigate(origin.to, {state: origin.state})

    const onComplete = async () => {
        const form = formRef.current
        if (!form || busy || isSyncingFiles(form)) return
        setValidating(true)
        let submission: {data: Record<string, unknown>}
        try {
            submission = await form.submit()
        } catch {
            return
        } finally {
            setValidating(false)
        }
        submit.mutate(
            {taskId, data: {data: JSON.stringify(submission.data)}},
            {
                onSuccess: () => {
                    addToast({kind: 'success', title: t('taken.detail.completed')})
                    goBack()
                },
            },
        )
    }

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
            {task.beschrijving && <p className="taken-detail__description">{task.beschrijving}</p>}
            {data.readOnly && task.canClaim && (
                <ActionableNotification
                    kind="info"
                    inline
                    lowContrast
                    hideCloseButton
                    hasFocus={false}
                    title={t('taken.detail.readOnly.claimable')}
                    actionButtonLabel={t(
                        claim.isPending ? 'taken.detail.claiming' : 'taken.detail.claim',
                    )}
                    onActionButtonClick={() => !claim.isPending && onClaim()}
                    className="taken-detail__notification"
                />
            )}
            {task.sectionTask && task.formTab && (
                <ActionableNotification
                    kind="info"
                    inline
                    lowContrast
                    hideCloseButton
                    hasFocus={false}
                    title={t('taken.detail.section.title')}
                    subtitle={t('taken.detail.section.body')}
                    actionButtonLabel={t('taken.detail.section.open')}
                    onActionButtonClick={() =>
                        navigate(`/dossiers/${task.dossier.id}?tab=${task.formTab}`)
                    }
                    className="taken-detail__notification"
                />
            )}
            {data.readOnly && !task.canClaim && !task.sectionTask && (
                <InlineNotification
                    kind="info"
                    lowContrast
                    hideCloseButton
                    title={t('taken.detail.readOnly.title')}
                    subtitle={
                        task.assignee
                            ? t('taken.detail.readOnly.heldBy', {naam: task.assignee})
                            : t('taken.detail.readOnly.otherOrganisation', {voor: task.voor ?? ''})
                    }
                    className="taken-detail__notification"
                />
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
            {!task.sectionTask && (
                <div className="taken-detail__card">
                    {formUsable ? (
                        <TaskForm
                            definition={definition!}
                            readOnly={data.readOnly}
                            onReady={onFormReady}
                            fileService={task.canSubmit ? fileService : undefined}
                        />
                    ) : (
                        <ErrorState title={t('taken.detail.formError')} />
                    )}
                    {task.canSubmit && formUsable && (
                        <>
                            {submitErrorKey && (
                                <InlineNotification
                                    kind="error"
                                    lowContrast
                                    hideCloseButton
                                    title={t(submitErrorKey)}
                                    className="taken-detail__notification"
                                />
                            )}
                            <div className="taken-detail__form-actions">
                                <Button size="md" onClick={onComplete} disabled={busy}>
                                    {t(completeLabel)}
                                </Button>
                                <Button size="md" kind="secondary" onClick={goBack} disabled={busy}>
                                    {t('taken.detail.cancel')}
                                </Button>
                            </div>
                        </>
                    )}
                </div>
            )}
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

function submitError(error: unknown) {
    if (!error) return null
    const status = (error as {status?: number}).status
    if (status === 409) return 'taken.detail.submitConflict'
    if (status === 400) return 'taken.detail.submitInvalid'
    if (status === 422) return 'taken.detail.submitRefused'
    return 'taken.detail.submitFailed'
}

function isSyncingFiles(form: Webform) {
    let syncing = false
    form.everyComponent((component: {isSyncing?: boolean}) => {
        if (component.isSyncing) syncing = true
    })
    return syncing
}
