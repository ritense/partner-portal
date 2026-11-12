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
import {NavLink} from 'react-router-dom'
import {useTranslation} from 'react-i18next'
import {beheerRoute, routes, type AppRoute} from '@/config/routes'
import {useCaseList} from '@/api/cases'

/**
 * Plain markup rather than Carbon's `SideNav`, for the same reason as the header: the
 * prototype's nav is a set of rounded pills in a column beside the content, not Carbon's
 * full-bleed fixed rail.
 */
export function AppSideNav() {
    const {t} = useTranslation()
    // Same unfiltered call that feeds the Dossiers table when no filters are selected — one
    // round trip, two usages: the "Open taken" column and this nav badge.
    const {data} = useCaseList()

    const item = (route: AppRoute) => {
        const Icon = route.icon
        const badge = route.showBadge && data && data.openTaskTotal > 0 ? data.openTaskTotal : null
        return (
            <li key={route.key}>
                <NavLink
                    to={route.path}
                    end={route.path === '/'}
                    className={({isActive}) =>
                        isActive ? 'pp-nav__link pp-nav__link--active' : 'pp-nav__link'
                    }
                >
                    <Icon size={20} />
                    <span className="pp-nav__label">{t(route.labelKey)}</span>
                    {badge !== null && <span className="pp-nav__badge">{badge}</span>}
                </NavLink>
            </li>
        )
    }

    return (
        <nav className="pp-nav" aria-label={t('app.title')}>
            <ul className="pp-nav__list">{routes.map(item)}</ul>
            <hr className="pp-nav__divider" />
            <ul className="pp-nav__list">{item(beheerRoute)}</ul>
        </nav>
    )
}
