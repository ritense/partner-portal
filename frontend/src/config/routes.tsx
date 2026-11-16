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
import type {ComponentType, ReactElement} from 'react'
import {Navigate} from 'react-router-dom'
import {Chat, Email, Folder, Home, Task, UserMultiple} from '@carbon/react/icons'
import {PlaceholderPage} from '@/pages/PlaceholderPage'
import {DossiersPage} from '@/pages/DossiersPage'
import {CaseDetailPage} from '@/pages/CaseDetailPage'
import {DocumentsTab} from '@/pages/caseDetail/DocumentsTab'
import {DocumentEditorPage} from '@/pages/caseDetail/DocumentEditorPage'
import {PlaceholderTab} from '@/pages/caseDetail/PlaceholderTab'
import {CASE_DETAIL_TABS, DEFAULT_CASE_DETAIL_TAB} from '@/pages/caseDetail/tabs'

type CarbonIcon = ComponentType<{size?: number}>

/**
 * A route below a nav entry. It carries no `icon` or `labelKey` because it never appears in the
 * nav — only its ancestor does.
 *
 * `children` here is React Router nesting in the ordinary sense: the parent renders an
 * `<Outlet/>` and the child renders into it. One level up, on [AppRoute], it is not — see there.
 */
export type AppSubRoute = {
    /** Relative to the parent's path; omitted on an index route. */
    path?: string
    index?: boolean
    element: ReactElement
    children?: AppSubRoute[]
}

export type AppRoute = {
    path: string
    key: string
    labelKey: string
    icon: CarbonIcon
    element: ReactElement
    /** Rendered next to the nav label (currently only Taken's open-task count). */
    showBadge?: boolean
    /**
     * Deeper URLs under this nav entry, declared here so this table stays the one place a path
     * is written down — it is consumed twice, by the router *and* by the side nav, and that
     * contract is worth keeping.
     *
     * These are URL children, not layout children: `/dossiers` is a leaf page, and
     * `/dossiers/:caseId` is a page in its own right rather than something rendered inside the
     * list. `App.tsx` therefore renders them as siblings with their paths joined. Nesting in the
     * React Router sense starts one level further down, inside `CaseDetailPage`, whose tab panel
     * is the `<Outlet/>` for whichever tab the URL names.
     */
    children?: AppSubRoute[]
}

// Declarative route table that also drives the side nav, in the prototype's order.
export const routes: AppRoute[] = [
    {
        path: '/',
        key: 'home',
        labelKey: 'nav.home',
        icon: Home,
        element: <PlaceholderPage titleKey="nav.home" />,
    },
    {
        path: '/dossiers',
        key: 'dossiers',
        labelKey: 'nav.dossiers',
        icon: Folder,
        element: <DossiersPage />,
        children: [
            // The editor is a sibling of the case page, not one of its tabs: the prototype draws
            // it full-page with its own breadcrumb, and a tab bar across the top of a document
            // somebody is writing would be in the way. React Router ranks by specificity, so the
            // four-segment path wins over the case page's own tabs without relying on order.
            {
                path: ':caseId/documenten/:resourceId',
                element: <DocumentEditorPage />,
            },
            {
                path: ':caseId',
                element: <CaseDetailPage />,
                children: [
                    // /dossiers/:caseId with no tab lands on the only built one, replacing the
                    // history entry so the back button returns to the list rather than bouncing.
                    {index: true, element: <Navigate to={DEFAULT_CASE_DETAIL_TAB} replace />},
                    ...CASE_DETAIL_TABS.map((tab) => ({
                        path: tab.segment,
                        element:
                            tab.segment === DEFAULT_CASE_DETAIL_TAB ? (
                                <DocumentsTab />
                            ) : (
                                <PlaceholderTab titleKey={tab.labelKey} />
                            ),
                    })),
                ],
            },
        ],
    },
    {
        path: '/taken',
        key: 'taken',
        labelKey: 'nav.taken',
        icon: Task,
        element: <PlaceholderPage titleKey="nav.taken" />,
        showBadge: true,
    },
    {
        path: '/berichten',
        key: 'berichten',
        labelKey: 'nav.berichten',
        icon: Email,
        element: <PlaceholderPage titleKey="nav.berichten" />,
    },
    {
        path: '/gesprekken',
        key: 'gesprekken',
        labelKey: 'nav.gesprekken',
        icon: Chat,
        element: <PlaceholderPage titleKey="nav.gesprekken" />,
    },
]

// Beheer sits below a divider, separate from the main section above.
export const beheerRoute: AppRoute = {
    path: '/beheer',
    key: 'beheer',
    labelKey: 'nav.beheer',
    icon: UserMultiple,
    element: <PlaceholderPage titleKey="nav.beheer" />,
}

export const allRoutes: AppRoute[] = [...routes, beheerRoute]
