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
import type {CaseTabDto} from '@/api/generated/models/caseTabDto'
import {EmptyState} from '@/components/EmptyState'
import {DocumentsTab} from '@/pages/case-detail/DocumentsTab'
import {FormTabPanel} from '@/pages/case-detail/FormTabPanel'
import {TasksTab} from '@/pages/case-detail/TasksTab'
import {WidgetsTabPanel} from '@/pages/case-detail/WidgetsTabPanel'

interface CaseTabPanelProps {
    caseId: string
    tab: CaseTabDto
    active: boolean
}

/**
 * Valtimo's own Documenten tab (`standard`, contentKey `documents`). Valtimo draws its documents
 * component for it; the portal draws the collaborative Documenten over the same files.
 */
const DOCUMENTS_CONTENT_KEY = 'documents'

// A tab the portal adds itself (`tabType: portal`), drawn from the portal's own task API.
const TASKS_CONTENT_KEY = 'taken'

/**
 * One tab of the case detail screen, dispatched on what Valtimo says it is.
 *
 * Nothing here decides *which* tabs exist — that is the case-tab configuration, filtered by the
 * caller's `CaseTab` view permission before it ever reaches the browser. This only decides how
 * to draw one, and says so plainly when the portal has no renderer for the type.
 */
export function CaseTabPanel({caseId, tab, active}: CaseTabPanelProps) {
    const {t} = useTranslation()

    switch (tab.tabType) {
        // A Valtimo tab carrying a portal form's widget: the backend retypes it and names the form.
        case 'form':
            return <FormTabPanel caseId={caseId} formKey={tab.contentKey} />
        case 'widgets':
            return <WidgetsTabPanel caseId={caseId} tabKey={tab.key} active={active} />
        case 'portal':
            if (tab.contentKey === TASKS_CONTENT_KEY) {
                return <TasksTab caseId={caseId} />
            }
            return <EmptyState title={t('caseDetail.tabs.unsupported')} />
        case 'standard':
            if (tab.contentKey === DOCUMENTS_CONTENT_KEY) {
                return <DocumentsTab caseId={caseId} />
            }
            return <EmptyState title={t('caseDetail.tabs.unsupported')} />
        default:
            return <EmptyState title={t('caseDetail.tabs.unsupported')} />
    }
}
