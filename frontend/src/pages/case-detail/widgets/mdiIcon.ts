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
import {createElement, type ComponentType, type ReactNode} from 'react'
import {
    Calendar,
    Chat,
    CheckboxChecked,
    Currency,
    Document,
    Email,
    Folder,
    Information,
    List,
    Medication,
    Task,
    User,
    UserMultiple,
} from '@carbon/react/icons'

type CarbonIcon = ComponentType<{size?: number}>

// Valtimo configures widget icons by MDI name; the portal speaks Carbon, so only a known set maps.
const ICONS: Record<string, CarbonIcon> = {
    'file-document': Document,
    folder: Folder,
    'checkbox-marked': CheckboxChecked,
    'check-box': CheckboxChecked,
    message: Chat,
    comment: Chat,
    chat: Chat,
    email: Email,
    account: User,
    'account-group': UserMultiple,
    calendar: Calendar,
    information: Information,
    'currency-eur': Currency,
    cash: Currency,
    'clipboard-check': Task,
    pill: Medication,
    'format-list-bulleted': List,
}

export function widgetIcon(mdi: string | undefined, size = 16): ReactNode {
    const icon = mdi && ICONS[mdi.replace(/^mdi-/, '').replace(/-outline$/, '')]
    return icon ? createElement(icon, {size}) : null
}
