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
import {SkeletonText} from '@carbon/react'
import {usePluginTab} from '@/api/pluginTabs'
import {EmptyState} from '@/components/EmptyState'
import {PluginIframe} from '@/pages/case-detail/PluginIframe'

interface PluginTabPanelProps {
    caseId: string
    tabKey: string
    /** The tab's name from Valtimo's configuration — the frame's accessible label. */
    name: string
    active: boolean
}

/**
 * An `external_plugin` tab: ask the BFF where this tab's bundle lives, then mount it.
 *
 * The portal composes nothing here. A tab's `contentKey` is `{configurationId}[:{bundleKey}]` and
 * only Valtimo can resolve that into a bundle URL, so this is a fetch and a frame — which is also
 * why the portal never learns the plugin host's address.
 */
export function PluginTabPanel({caseId, tabKey, name, active}: PluginTabPanelProps) {
    const {t} = useTranslation()
    const {data, isLoading, notFound} = usePluginTab(caseId, tabKey, active)

    if (isLoading) {
        return (
            <div className="plugin-frame-skeleton">
                <SkeletonText heading width="40%" />
                <SkeletonText paragraph lineCount={4} />
            </div>
        )
    }

    // A refusal and an absence are the same neutral 404, and from in here they are also the same
    // sentence: the tab is listed but the portal cannot show it.
    if (notFound || !data) {
        return active ? <EmptyState title={t('caseDetail.plugin.failed')} /> : null
    }

    return (
        <PluginIframe
            bundleUrl={data.bundleUrl}
            context={data.context}
            title={name}
            caseId={caseId}
            tabKey={tabKey}
        />
    )
}
