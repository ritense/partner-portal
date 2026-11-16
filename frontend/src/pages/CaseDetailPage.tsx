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
import {Outlet, useLocation, useNavigate, useParams} from 'react-router-dom'
import {useTranslation} from 'react-i18next'
import {SkeletonText, Tab, TabList, TabPanel, TabPanels, Tabs, Tag} from '@carbon/react'
import {useCaseDetail} from '@/api/caseDetail'
import {errorStatus} from '@/api/mutator'
import {Breadcrumbs} from '@/components/Breadcrumbs'
import {ErrorState} from '@/components/ErrorState'
import {carbonTagType} from '@/pages/dossiers/statusTag'
import {CASE_DETAIL_TABS, DEFAULT_CASE_DETAIL_TAB} from '@/pages/caseDetail/tabs'

/** `/dossiers/:caseId/:tab` — the segment after the id, with the index route's default. */
function useSelectedTabIndex(): number {
    const {pathname} = useLocation()
    const segment = pathname.split('/')[3] ?? DEFAULT_CASE_DETAIL_TAB
    const index = CASE_DETAIL_TABS.findIndex((tab) => tab.segment === segment)
    return index === -1 ? CASE_DETAIL_TABS.findIndex((t) => t.segment === DEFAULT_CASE_DETAIL_TAB) : index
}

/**
 * The case detail screen: breadcrumb, header, and a tab bar whose selection is the URL.
 *
 * Carbon's `Tabs` has no routing of its own — `href` on a `Tab` does not change the URL — so the
 * page drives `selectedIndex` from the path and navigates in `onChange`.
 */
export function CaseDetailPage() {
    const {t} = useTranslation()
    const {caseId = ''} = useParams()
    const navigate = useNavigate()
    const selectedIndex = useSelectedTabIndex()
    const {data, isLoading, error} = useCaseDetail(caseId)

    if (error) {
        // A case absent from this user's search result is one they may not open.
        const denied = errorStatus(error) === 403
        return (
            <div className="case-detail">
                <Breadcrumbs
                    crumbs={[
                        {label: t('nav.home'), to: '/'},
                        {label: t('nav.dossiers'), to: '/dossiers'},
                    ]}
                />
                <ErrorState
                    title={denied ? t('caseDetail.errors.deniedTitle') : t('caseDetail.errors.loadTitle')}
                    description={
                        denied ? t('caseDetail.errors.deniedBody') : t('caseDetail.errors.loadBody')
                    }
                />
            </div>
        )
    }

    if (isLoading || !data) {
        return (
            <div className="case-detail">
                <SkeletonText width="30%" />
                <SkeletonText heading width="60%" />
                <SkeletonText width="45%" />
            </div>
        )
    }

    return (
        <div className="case-detail">
            <Breadcrumbs
                crumbs={[
                    {label: t('nav.home'), to: '/'},
                    {label: t('nav.dossiers'), to: '/dossiers'},
                    {label: data.naam},
                ]}
            />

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

            <Tabs
                selectedIndex={selectedIndex}
                onChange={({selectedIndex: next}) =>
                    navigate(`/dossiers/${caseId}/${CASE_DETAIL_TABS[next].segment}`)
                }
            >
                <TabList aria-label={t('caseDetail.tabsLabel')}>
                    {CASE_DETAIL_TABS.map((tab) => (
                        <Tab key={tab.segment}>{t(tab.labelKey)}</Tab>
                    ))}
                </TabList>
                <TabPanels>
                    {CASE_DETAIL_TABS.map((tab, index) => (
                        // Carbon renders every panel and merely marks the inactive ones
                        // `hidden`, so the `<Outlet/>` goes in the selected panel only — six
                        // Outlets would mount the active tab's component six times over.
                        <TabPanel key={tab.segment}>
                            {index === selectedIndex ? <Outlet /> : null}
                        </TabPanel>
                    ))}
                </TabPanels>
            </Tabs>
        </div>
    )
}
