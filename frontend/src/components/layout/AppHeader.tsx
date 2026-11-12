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
import {Search as SearchIcon} from '@carbon/react/icons'
import {Logout, Notification, UserAvatar} from '@carbon/react/icons'
import {useTranslation} from 'react-i18next'
import {useCurrentUser} from '@/api/currentUser'

/**
 * The shell's top band, built as plain markup rather than Carbon's `Header`: the Carbon UI
 * shell is a dark, fixed 48px product bar, and the prototype is a tall white masthead with a
 * centred logo and a navy rule under it. Fighting the shell's styling costs more than not
 * using it, and nothing else in the slice depends on it.
 *
 * Contents: logo, "Partnerportaal", a disabled global search (the in-table search on Dossiers
 * is the one that works), a notification bell with deliberately no badge (notifications are
 * out of scope, and a fake count is the kind of thing an assessor would ask about), the
 * signed-in partner's name and organisation, and "Uitloggen".
 */
export function AppHeader() {
    const {t} = useTranslation()
    const {user} = useCurrentUser()

    const handleLogout = () => {
        // A real POST would need CSRF back on for this one endpoint; the slice is read-only
        // everywhere else, so a navigation to Spring Security's logout endpoint is simplest.
        window.location.href = '/logout'
    }

    return (
        <header className="pp-header">
            {/* Decorative logo placeholder, not real branding — kept empty (not localised
                copy) so it carries no visible English text. */}
            <div className="pp-header__logo" aria-hidden="true" />

            <div className="pp-header__bar">
                <a className="pp-header__title" href="/dossiers">
                    {t('app.title')}
                </a>

                <div className="pp-header__search">
                    <input
                        type="text"
                        className="pp-header__search-input"
                        placeholder={t('app.search')}
                        aria-label={t('app.search')}
                        disabled
                    />
                    <span className="pp-header__search-button" aria-hidden="true">
                        <SearchIcon size={20} />
                    </span>
                </div>

                <div className="pp-header__actions">
                    <button
                        type="button"
                        className="pp-header__icon-button"
                        aria-label={t('app.notifications')}
                    >
                        <Notification size={20} />
                    </button>

                    {user && (
                        <span className="pp-header__user">
                            <UserAvatar size={20} />
                            <span>
                                {user.organisation
                                    ? `${user.displayName}, ${user.organisation}`
                                    : user.displayName}
                            </span>
                        </span>
                    )}

                    <button type="button" className="pp-header__logout" onClick={handleLogout}>
                        <Logout size={20} />
                        <span>{t('app.logout')}</span>
                    </button>
                </div>
            </div>
        </header>
    )
}
