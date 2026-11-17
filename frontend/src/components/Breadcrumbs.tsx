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
import {Link} from 'react-router-dom'
import {Breadcrumb, BreadcrumbItem} from '@carbon/react'

export interface Crumb {
    label: string
    /** Omitted on the last crumb, which is the page you are already on. */
    to?: string
    /**
     * Router state to carry back. The Dossiers crumb uses it to hand the list its own URL again,
     * so following it restores the filters the row was opened from.
     */
    state?: unknown
}

/**
 * Carbon's `Breadcrumb`, used as-is. Linked crumbs render a react-router `Link` rather than a
 * bare `href`, so following one stays a client-side navigation.
 */
export function Breadcrumbs({crumbs}: {crumbs: Crumb[]}) {
    return (
        <Breadcrumb noTrailingSlash className="pp-breadcrumbs">
            {crumbs.map((crumb) => (
                <BreadcrumbItem
                    key={`${crumb.label}-${crumb.to ?? 'current'}`}
                    isCurrentPage={!crumb.to}
                >
                    {crumb.to ? (
                        <Link to={crumb.to} state={crumb.state}>
                            {crumb.label}
                        </Link>
                    ) : (
                        <span>{crumb.label}</span>
                    )}
                </BreadcrumbItem>
            ))}
        </Breadcrumb>
    )
}
