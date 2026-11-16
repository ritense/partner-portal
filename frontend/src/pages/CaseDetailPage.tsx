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
import {Link, useLocation, useParams, useSearchParams} from 'react-router-dom'
import {useTranslation} from 'react-i18next'
import {SkeletonText, Tab, TabList, TabPanel, TabPanels, Tabs, Tag} from '@carbon/react'
import {ArrowLeft} from '@carbon/react/icons'
import {useCaseDetail} from '@/api/cases'
import {carbonTagType} from '@/pages/dossiers/statusTag'
import {EmptyState} from '@/components/EmptyState'
import {CaseTabPanel} from '@/pages/case-detail/CaseTabPanel'

export function CaseDetailPage() {
    const {t} = useTranslation()
    const {id} = useParams<{id: string}>()
    const location = useLocation()
    const [params, setParams] = useSearchParams()
    const {data, isLoading, notFound} = useCaseDetail(id ?? '')

    // The row that opened this page passes its list URL as `from`, so Back keeps the filters;
    // a deep-linked visitor has no such state and falls back to the unfiltered list.
    const backTo = (location.state as {from?: string} | null)?.from ?? '/dossiers'
    const back = (
        <Link to={backTo} className="case-detail-page__back">
            <ArrowLeft size={16} />
            <span>{t('detail.back')}</span>
        </Link>
    )

    if (isLoading) {
        return (
            <div className="case-detail-page">
                {back}
                <SkeletonText heading width="40%" />
                <SkeletonText width="20%" />
            </div>
        )
    }

    if (notFound) {
        return (
            <div className="case-detail-page">
                {back}
                <EmptyState title={t('detail.notFound')} />
            </div>
        )
    }

    if (!data) {
        return (
            <div className="case-detail-page">
                {back}
                <EmptyState title={t('detail.error')} />
            </div>
        )
    }

    const tabs = data.tabs
    const activeIndex = Math.max(0, tabs.findIndex((tab) => tab.key === params.get('tab')))
    // Replace, not push, so browser Back still leaves detail in one step; carry the state so the
    // back link keeps the list's filters.
    const selectTab = (index: number) =>
        setParams({tab: tabs[index].key}, {replace: true, state: location.state})

    return (
        <div className="case-detail-page">
            {back}
            <h1>{data.naam}</h1>
            <div className="case-detail-page__meta">
                <span>{data.zaaknummer}</span>
                <span>{data.soort}</span>
                {data.status && (
                    <Tag type={carbonTagType(data.status.color)} size="sm">
                        {data.status.title}
                    </Tag>
                )}
            </div>
            <div className="case-detail-page__body">
                {tabs.length === 0 ? (
                    <EmptyState title={t('detail.tabs.empty')} />
                ) : (
                    <Tabs selectedIndex={activeIndex} onChange={({selectedIndex}) => selectTab(selectedIndex)}>
                        <TabList aria-label={t('detail.tabs.label')}>
                            {tabs.map((tab) => (
                                <Tab key={tab.key}>{tab.name || tab.key}</Tab>
                            ))}
                        </TabList>
                        <TabPanels>
                            {tabs.map((tab, index) => (
                                <TabPanel key={tab.key}>
                                    <CaseTabPanel caseId={data.id} tab={tab} active={index === activeIndex} />
                                </TabPanel>
                            ))}
                        </TabPanels>
                    </Tabs>
                )}
            </div>
        </div>
    )
}
