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
import type {WidgetPage} from '@/pages/case-detail/widgets/page'

/** The empty and "more than shown" notices shared by table and collection widgets. */
export function PageNotice({page}: {page: WidgetPage}) {
    const {t} = useTranslation()
    if (page.content.length === 0) {
        return <p className="widget-card__notice">{t('caseDetail.widgets.noResults')}</p>
    }
    if (page.totalElements > page.content.length) {
        return (
            <p className="widget-card__notice">
                {t('caseDetail.widgets.partial', {shown: page.content.length, total: page.totalElements})}
            </p>
        )
    }
    return null
}
