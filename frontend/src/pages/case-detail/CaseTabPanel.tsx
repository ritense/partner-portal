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
import {WidgetsTabPanel} from '@/pages/case-detail/WidgetsTabPanel'

interface CaseTabPanelProps {
    caseId: string
    tab: CaseTabDto
    active: boolean
}

/**
 * The portal's `contentKey` for the collaborative Documenten tab.
 *
 * It is a `custom` tab in Valtimo's case-tab configuration, not a `standard`/`documents` one.
 * That is deliberate: `standard`/`documents` is Valtimo's *own* Documenten tab, and Valtimo
 * seeds a tab with exactly that shape ("Files") when a case definition is deployed — dispatching
 * on it would render this panel twice. `custom` is accepted by the importer and comes back
 * through `GET /api/v1/document/{id}/tab` unchanged; verified against the running 13.53.0.
 */
const DOCUMENTS_CONTENT_KEY = 'documenten'

// `custom` for the same reason the one above is, plus one: a `formio` tab would need a renderer
// neither half of this project has.
const FORM_CONTENT_KEY = 'risicoduiding'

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
        case 'widgets':
            return <WidgetsTabPanel caseId={caseId} tabKey={tab.key} active={active} />
        case 'custom':
            if (tab.contentKey === DOCUMENTS_CONTENT_KEY) {
                return <DocumentsTab caseId={caseId} />
            }
            if (tab.contentKey === FORM_CONTENT_KEY) {
                return <FormTabPanel caseId={caseId} />
            }
            return <EmptyState title={t('caseDetail.tabs.unsupported')} />
        default:
            return <EmptyState title={t('caseDetail.tabs.unsupported')} />
    }
}
