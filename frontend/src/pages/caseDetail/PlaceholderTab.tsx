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
import {useTranslation} from 'react-i18next'
import {EmptyState} from '@/components/EmptyState'

interface PlaceholderTabProps {
    /** i18next key for the tab's own label, used as the empty state's headline. */
    titleKey: string
}

/**
 * The five tabs this slice does not build, rendered the same way the five unbuilt nav routes
 * are: an honest empty page rather than a missing one, so the screen reads as designed.
 */
export function PlaceholderTab({titleKey}: PlaceholderTabProps) {
    const {t} = useTranslation()
    return <EmptyState title={t(titleKey)} description={t('placeholder.body')} />
}
