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
import {SkeletonText} from '@carbon/react'
import {ArrowLeft} from '@carbon/react/icons'
import {useTaskDetail} from '@/api/tasks'
import {EmptyState} from '@/components/EmptyState'

/** Stands in for the task page until Feature 5 builds it: the way in and back out work already. */
export function TaskDetailPlaceholder() {
    const {t} = useTranslation()
    const {taskId = ''} = useParams()
    const location = useLocation()
    const {data, isLoading, notFound} = useTaskDetail(taskId)

    // The list that opened this page passes its URL as `from`, filters included; a deep link
    // has none and falls back to the plain list.
    const backTo = (location.state as {from?: string} | null)?.from ?? '/taken'
    const back = (
        <Link to={backTo} className="taken-detail__back">
            <ArrowLeft size={16} />
            {t('taken.detail.back')}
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

    if (isLoading || !data) {
        return (
            <div className="taken-detail">
                {back}
                <SkeletonText heading width="50%" />
            </div>
        )
    }

    return (
        <div className="taken-detail">
            {back}
            <h1>{data.task.naam}</h1>
            {data.task.beschrijving && (
                <p className="taken-detail__description">{data.task.beschrijving}</p>
            )}
            <EmptyState title={t('placeholder.title')} description={t('placeholder.body')} />
        </div>
    )
}
