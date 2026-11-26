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
import {Logout, Notification, UserAvatar} from '@carbon/react/icons'
import {useTranslation} from 'react-i18next'
import {useCurrentUser} from '@/api/currentUser'
import {readCsrfToken} from '@/api/mutator'

/**
 * The shell's top band, built as plain markup rather than Carbon's `Header`: the Carbon UI
 * shell is a dark, fixed 48px product bar, and the prototype is a tall white masthead with a
 * centred logo and a navy rule under it. Fighting the shell's styling costs more than not
 * using it, and nothing else in the slice depends on it.
 *
 * Contents: the Rijksoverheid logo, "Partnerportaal", a notification bell with deliberately no
 * badge, the signed-in partner's name and organisation, and "Uitloggen".
 *
 * The prototype's global search box is deliberately absent, as is a count on the bell: neither
 * is built in this slice, and a control that does nothing is a question asked in the demo room
 * for no benefit. The search that works is the one above the Dossiers table.
 */
export function AppHeader() {
    const {t} = useTranslation()
    const {user} = useCurrentUser()

    /**
     * CSRF makes Spring Security's logout POST-only, so the plain navigation that stood here is
     * now a 405. A form rather than `fetch`: logout ends in a 302 to Keycloak's end-session
     * endpoint, which only a top-level navigation can follow. The token goes in `_csrf` because
     * a form cannot set a header — which is why the backend uses the non-masking CSRF handler.
     */
    const handleLogout = () => {
        const form = document.createElement('form')
        form.method = 'POST'
        form.action = '/logout'

        const token = readCsrfToken()
        if (token) {
            const field = document.createElement('input')
            field.type = 'hidden'
            field.name = '_csrf'
            field.value = token
            form.appendChild(field)
        }

        document.body.appendChild(form)
        form.submit()
    }

    return (
        <header className="pp-header">
            {/* The Rijksoverheid beeldmerk, served from `public/` rather than imported, so the
                one file a deployment would swap for another organisation's mark is a file on
                disk and not a hashed build artefact. */}
            <img className="pp-header__logo" src="/rijksoverheid-logo.png" alt={t('app.logo')} />

            <div className="pp-header__bar">
                <a className="pp-header__title" href="/dossiers">
                    {t('app.title')}
                </a>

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
