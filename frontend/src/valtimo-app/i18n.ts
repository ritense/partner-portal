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
import i18n from 'i18next'
import {initReactI18next} from 'react-i18next'
import nlCommon from '@/i18n/locales/nl/common.json'

/**
 * The portal's texts, without its language detector: the tab runs on an opaque origin, where
 * reading `localStorage` throws.
 */
void i18n.use(initReactI18next).init({
    resources: {nl: {common: nlCommon}},
    lng: 'nl',
    fallbackLng: 'nl',
    defaultNS: 'common',
    ns: ['common'],
    interpolation: {escapeValue: false},
})

export default i18n
