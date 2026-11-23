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
import React from 'react'
import ReactDOM from 'react-dom/client'
import './i18n'
import '@/styles/fonts.css'
import '@/styles/index.scss'
import './valtimo-app.scss'
import {sdk} from './api'
import {DocumentenApp} from './DocumentenApp'

// `ready` is what makes Valtimo send `init` (and stop showing its spinner); rendered after that,
// because before it the SDK has no context and so no case.
sdk.emit('ready', {})
void sdk.ready().then(() => {
    ReactDOM.createRoot(document.getElementById('root')!).render(
        <React.StrictMode>
            <DocumentenApp />
        </React.StrictMode>,
    )
})
