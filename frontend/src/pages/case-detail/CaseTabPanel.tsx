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
import {WidgetsTabPanel} from '@/pages/case-detail/WidgetsTabPanel'

interface CaseTabPanelProps {
    caseId: string
    tab: CaseTabDto
    active: boolean
}

export function CaseTabPanel({caseId, tab, active}: CaseTabPanelProps) {
    const {t} = useTranslation()

    switch (tab.tabType) {
        case 'widgets':
            return <WidgetsTabPanel caseId={caseId} tabKey={tab.key} active={active} />
        default:
            return <EmptyState title={t('detail.tabs.unsupported')} />
    }
}
