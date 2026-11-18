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
import {lazy, Suspense, type ComponentType, type ReactElement} from 'react'
import {Navigate} from 'react-router-dom'
import {SkeletonText} from '@carbon/react'
import {Chat, Email, Folder, Task, UserMultiple} from '@carbon/react/icons'
import {PlaceholderPage} from '@/pages/PlaceholderPage'
import {DossiersPage} from '@/pages/DossiersPage'
import {TakenPage} from '@/pages/TakenPage'
import {CaseDetailPage} from '@/pages/CaseDetailPage'
import {DocumentEditorPage} from '@/pages/case-detail/DocumentEditorPage'

type CarbonIcon = ComponentType<{size?: number}>

export type AppRoute = {
    path: string
    key: string
    labelKey: string
    icon: CarbonIcon
    element: ReactElement
    /** Rendered next to the nav label (currently only Taken's open-task count). */
    showBadge?: boolean
}

// Declarative route table that also drives the side nav, in the prototype's order.
export const routes: AppRoute[] = [
    {
        path: '/dossiers',
        key: 'dossiers',
        labelKey: 'nav.dossiers',
        icon: Folder,
        element: <DossiersPage />,
    },
    {
        path: '/taken',
        key: 'taken',
        labelKey: 'nav.taken',
        icon: Task,
        element: <TakenPage />,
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

// Routes that are reachable but carry no nav entry (no icon/label): case detail opens from a
// row in the Dossiers table, not from the side nav.
export type ContentRoute = {
    path: string
    element: ReactElement
}

const TaskDetailPage = lazy(() =>
    import('@/pages/taken/TaskDetailPage').then((module) => ({default: module.TaskDetailPage})),
)

export const detailRoutes: ContentRoute[] = [
    // Keycloak sends the browser back to the site root after login, so `/` has to lead somewhere.
    {path: '/', element: <Navigate to="/dossiers" replace />},
    // The case page itself. Its tabs are not routes — they come from Valtimo's case-tab
    // configuration and live in `?tab=<key>` — so there is nothing nested under this one.
    {path: '/dossiers/:caseId', element: <CaseDetailPage />},
    // The editor is a sibling of the case page, not one of its tabs, so no tab bar sits above a
    // document somebody is writing. React Router ranks by specificity, so this four-segment path
    // wins over the case page without relying on order.
    {path: '/dossiers/:caseId/documenten/:resourceId', element: <DocumentEditorPage />},
    // Loaded on demand: the task page brings the FormIO renderer, which nothing else needs.
    {
        path: '/taken/:taskId',
        element: (
            <Suspense fallback={<SkeletonText heading width="50%" />}>
                <TaskDetailPage />
            </Suspense>
        ),
    },
]
