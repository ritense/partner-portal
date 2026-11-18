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
import {useLocation, useParams, useSearchParams} from 'react-router-dom'
import {useTranslation} from 'react-i18next'
import {SkeletonText, Tab, TabList, TabPanel, TabPanels, Tabs, Tag} from '@carbon/react'
import {useCaseDetail} from '@/api/cases'
import {Breadcrumbs} from '@/components/Breadcrumbs'
import {EmptyState} from '@/components/EmptyState'
import {carbonTagType} from '@/pages/dossiers/statusTag'
import {CaseTabPanel} from '@/pages/case-detail/CaseTabPanel'
import {TAKEN_TAB} from '@/pages/case-detail/portalTabs'

/**
 * The case detail screen: breadcrumb, header, and a tab bar that is Valtimo's.
 *
 * All tabs but one come from Valtimo. `CaseDetailDto.tabs` is the case-tab configuration Valtimo
 * holds for this case definition, which it filters by the caller's `CaseTab` view permission —
 * so what a partner sees is governed by PBAC rather than by a list in the frontend. The one
 * exception is Taken, which the portal appends itself so that every case has one, whatever is
 * configured. Each tab is dispatched on its `tabType`/`contentKey` by `CaseTabPanel`; a type the
 * portal has no renderer for says so rather than rendering an empty frame.
 *
 * Which tab is open lives in `?tab=<key>`, so a tab is a link somebody can send. The document
 * editor is *not* a tab — it is a sibling route, so no tab bar sits above a document somebody is
 * writing.
 */
export function CaseDetailPage() {
    const {t} = useTranslation()
    const {caseId = ''} = useParams()
    const location = useLocation()
    const [params, setParams] = useSearchParams()
    const {data, isLoading, notFound} = useCaseDetail(caseId)

    // The row that opened this page passes its list URL as `from`, so the Dossiers crumb keeps the
    // filters; a deep-linked visitor has no such state and falls back to the unfiltered list.
    const dossiersTo = (location.state as {from?: string} | null)?.from ?? '/dossiers'
    const crumbs = (naam?: string) => (
        <Breadcrumbs
            crumbs={[
                {label: t('nav.home'), to: '/'},
                {label: t('nav.dossiers'), to: dossiersTo, state: location.state},
                ...(naam ? [{label: naam}] : []),
            ]}
        />
    )

    if (isLoading) {
        return (
            <div className="case-detail">
                {crumbs()}
                <SkeletonText heading width="60%" />
                <SkeletonText width="45%" />
            </div>
        )
    }

    // A case this partner may not see and a case that does not exist are the same 404, on
    // purpose: the portal never confirms a case's existence to somebody who is not on it.
    if (notFound) {
        return (
            <div className="case-detail">
                {crumbs()}
                <EmptyState title={t('caseDetail.errors.notFound')} />
            </div>
        )
    }

    if (!data) {
        return (
            <div className="case-detail">
                {crumbs()}
                <EmptyState title={t('caseDetail.errors.loadTitle')} />
            </div>
        )
    }

    // The portal's own tab claims its key: a Valtimo tab configured as `taken` would make
    // `?tab=taken` ambiguous, so that one gives way.
    const tabs = [
        ...data.tabs.filter((tab) => tab.key !== TAKEN_TAB.key),
        {...TAKEN_TAB, name: t('caseDetail.tabs.taken')},
    ]
    const activeIndex = Math.max(
        0,
        tabs.findIndex((tab) => tab.key === params.get('tab')),
    )
    // Replace, not push, so browser Back still leaves detail in one step; carry the state so the
    // Dossiers crumb keeps the list's filters.
    const selectTab = (index: number) =>
        setParams({tab: tabs[index].key}, {replace: true, state: location.state})

    return (
        <div className="case-detail">
            {crumbs(data.naam)}

            <header className="case-detail__header">
                <h1 className="case-detail__title">{data.naam}</h1>
                <p className="case-detail__meta">
                    <span>{t('caseDetail.zaaknummer', {zaaknummer: data.zaaknummer})}</span>
                    {data.status && (
                        <Tag type={carbonTagType(data.status.color)} size="sm">
                            {data.status.title}
                        </Tag>
                    )}
                </p>
                <p className="case-detail__participants">
                    <span className="case-detail__participants-label">{t('caseDetail.betrokken')}</span>{' '}
                    {data.participants.length === 0
                        ? t('caseDetail.betrokkenEmpty')
                        : data.participants.map((participant, index) => (
                            <span key={participant.username} className="case-detail__participant">
                                {index > 0 && ', '}
                                {participant.organisation}
                                {participant.role && (
                                    <span className="case-detail__participant-role">
                                        {` (${participant.role})`}
                                    </span>
                                )}
                            </span>
                        ))}
                </p>
            </header>

            <div className="case-detail__body">
                <Tabs
                    selectedIndex={activeIndex}
                    onChange={({selectedIndex}) => selectTab(selectedIndex)}
                >
                    <TabList aria-label={t('caseDetail.tabsLabel')}>
                        {tabs.map((tab) => (
                            <Tab key={tab.key}>{tab.name || tab.key}</Tab>
                        ))}
                    </TabList>
                    <TabPanels>
                        {tabs.map((tab, index) => (
                            // Carbon renders every panel and merely marks the inactive ones
                            // `hidden`, so a panel only mounts its content when it is the
                            // selected one — otherwise every tab's queries fire at once.
                            <TabPanel key={tab.key}>
                                {index === activeIndex ? (
                                    <CaseTabPanel caseId={data.id} tab={tab} active />
                                ) : null}
                            </TabPanel>
                        ))}
                    </TabPanels>
                </Tabs>
            </div>
        </div>
    )
}
