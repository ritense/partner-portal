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
import {useTranslation} from 'react-i18next'

interface TasksTabProps {
    caseId: string
}

/** The case's tasks: what is still open, for whom and by when, and what has been done. */
export function TasksTab({caseId}: TasksTabProps) {
    const {t} = useTranslation()

    return (
        <div className="case-tasks" data-case-id={caseId}>
            <section className="case-tasks__section">
                <h2 className="case-tasks__heading">{t('caseDetail.taken.open')}</h2>
                <p>{t('placeholder.body')}</p>
            </section>
            <section className="case-tasks__section">
                <h2 className="case-tasks__heading">{t('caseDetail.taken.afgerond')}</h2>
                <p>{t('placeholder.body')}</p>
            </section>
        </div>
    )
}
