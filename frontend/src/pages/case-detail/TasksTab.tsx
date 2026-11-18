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
import {Link, useLocation, useNavigate} from 'react-router-dom'
import {useTranslation} from 'react-i18next'
import {SkeletonText, Tag} from '@carbon/react'
import {useCaseTasks} from '@/api/tasks'
import type {TaskRowDto} from '@/api/generated/models/taskRowDto'
import {ErrorState} from '@/components/ErrorState'
import type {TaskOrigin} from '@/pages/taken/backLink'
import {taskStatus} from '@/pages/taken/taskStatus'
import {formatDate} from '@/utils/formatDate'

interface TasksTabProps {
    caseId: string
}

/** The case's tasks: what is still open, for whom and by when, and what has been done. */
export function TasksTab({caseId}: TasksTabProps) {
    const {t} = useTranslation()
    const {data, isLoading, error} = useCaseTasks(caseId)

    if (isLoading) {
        return (
            <div className="case-tasks">
                <SkeletonText heading width="20%" />
                <SkeletonText paragraph lineCount={3} />
            </div>
        )
    }
    if (error || !data) {
        return <ErrorState title={t('caseDetail.taken.error')} />
    }

    return (
        <div className="case-tasks">
            <section className="case-tasks__section">
                <h2 className="case-tasks__heading">{t('caseDetail.taken.open')}</h2>
                {data.open.length === 0 ? (
                    <p className="case-tasks__empty">{t('caseDetail.taken.emptyOpen')}</p>
                ) : (
                    <ul className="case-tasks__list">
                        {data.open.map((task) => (
                            <OpenTaskCard key={task.id} task={task} />
                        ))}
                    </ul>
                )}
            </section>
            <section className="case-tasks__section">
                <h2 className="case-tasks__heading">{t('caseDetail.taken.afgerond')}</h2>
                {data.afgerond.length === 0 ? (
                    <p className="case-tasks__empty">{t('caseDetail.taken.emptyAfgerond')}</p>
                ) : (
                    <ul className="case-tasks__list">
                        {data.afgerond.map((task, index) => (
                            // The case audit gives a completed task no id.
                            <CompletedTaskCard key={`${task.afgerondOp}-${index}`} task={task} />
                        ))}
                    </ul>
                )}
            </section>
        </div>
    )
}

function OpenTaskCard({task}: {task: TaskRowDto}) {
    const {t} = useTranslation()
    const location = useLocation()
    const navigate = useNavigate()
    // The case page keeps its own router state (the Dossiers filters); it travels along so the
    // way back restores both the tab and the case's crumb.
    const origin: TaskOrigin = {
        from: `${location.pathname}${location.search}`,
        fromState: location.state,
    }
    const to = `/taken/${task.id}`
    const {key, tagType} = taskStatus(task)
    const datum = task.uiterlijk ? formatDate(task.uiterlijk) : null

    let meta: string | null = null
    if (task.voor && datum) meta = t('caseDetail.taken.voorUiterlijk', {voor: task.voor, datum})
    else if (task.voor) meta = t('caseDetail.taken.voor', {voor: task.voor})
    else if (datum) meta = t('caseDetail.taken.uiterlijk', {datum})

    return (
        <li
            className="case-tasks__card case-tasks__card--link"
            onClick={() => navigate(to, {state: origin})}
        >
            <div>
                <Link
                    to={to}
                    state={origin}
                    className="case-tasks__name"
                    onClick={(e) => e.stopPropagation()}
                >
                    {task.naam}
                </Link>
                {meta && <div className="case-tasks__meta">{meta}</div>}
            </div>
            <div className="case-tasks__status">
                <div className="case-tasks__tags">
                    {!task.canClaim && !task.canSubmit && (
                        <Tag type="gray" size="sm">
                            {t('caseDetail.taken.alleenInzien')}
                        </Tag>
                    )}
                    <Tag type={tagType} size="sm">
                        {t(`taken.status.${key}`)}
                    </Tag>
                </div>
                {task.assignee && (
                    <div className="case-tasks__meta">
                        {t('taken.opgepaktDoor', {naam: task.assignee})}
                    </div>
                )}
            </div>
        </li>
    )
}

function CompletedTaskCard({task}: {task: TaskRowDto}) {
    const {t} = useTranslation()
    const datum = task.afgerondOp ? formatDate(task.afgerondOp) : ''

    return (
        <li className="case-tasks__card">
            <div>
                <div className="case-tasks__name">{task.naam}</div>
                <div className="case-tasks__meta">
                    {task.afgerondDoor
                        ? t('caseDetail.taken.afgerondOpDoor', {datum, door: task.afgerondDoor})
                        : t('caseDetail.taken.afgerondOp', {datum})}
                </div>
            </div>
            <div className="case-tasks__status">
                <Tag type="green" size="sm">
                    {t('taken.status.afgerond')}
                </Tag>
            </div>
        </li>
    )
}
