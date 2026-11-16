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
import {Suspense} from 'react'
import type {ReactElement} from 'react'
import {BrowserRouter, Route, Routes} from 'react-router-dom'
import {GlobalTheme, Loading} from '@carbon/react'
import {ToastProvider} from '@/providers/ToastProvider'
import {QueryProvider} from '@/providers/QueryProvider'
import {AppLayout} from '@/components/layout/AppLayout'
import type {AppSubRoute} from '@/config/routes'
import {allRoutes} from '@/config/routes'

/**
 * Sub-routes, still from the declarative table rather than hand-written JSX. Everything below a
 * nav entry nests in the React Router sense — a child renders into its parent's `<Outlet/>` —
 * which is how the case detail page becomes the layout for its own six tabs.
 */
function renderSubRoute(route: AppSubRoute, key: string): ReactElement {
    if (route.index) return <Route key={key} index element={route.element} />
    return (
        <Route key={key} path={route.path} element={route.element}>
            {route.children?.map((child, index) =>
                renderSubRoute(child, `${key}/${child.path ?? index}`),
            )}
        </Route>
    )
}

// No AuthProvider here, unlike the exchange scaffold: the browser holds no token. The BFF
// is a confidential OIDC client and the session is an httpOnly cookie, so there is nothing
// for the SPA to bridge — an expired/missing session surfaces as a 401 from the mutator,
// which redirects to Keycloak itself (see api/mutator.ts).
function App() {
    return (
        <GlobalTheme theme="white">
            <ToastProvider>
                <QueryProvider>
                    <BrowserRouter>
                        <AppLayout>
                            <Suspense fallback={<Loading withOverlay={false} />}>
                                <Routes>
                                    {allRoutes.flatMap(({path, element, children}) => [
                                        <Route key={path} path={path} element={element} />,
                                        ...(children ?? []).map((child) =>
                                            renderSubRoute(
                                                {...child, path: `${path}/${child.path}`},
                                                `${path}/${child.path}`,
                                            ),
                                        ),
                                    ])}
                                </Routes>
                            </Suspense>
                        </AppLayout>
                    </BrowserRouter>
                </QueryProvider>
            </ToastProvider>
        </GlobalTheme>
    )
}

export default App
