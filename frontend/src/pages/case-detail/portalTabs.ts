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
import type {CaseTabDto} from '@/api/generated/models/caseTabDto'

/**
 * The portal's own Taken tab, appended after Valtimo's on every case. `portal` is not one of
 * Valtimo's tab types (standard, widgets, formio, custom, documents), so it cannot be configured
 * by accident. The name is filled in from i18n where the tab list is built.
 */
export const TAKEN_TAB: Omit<CaseTabDto, 'name'> = {
    key: 'taken',
    tabType: 'portal',
    contentKey: 'taken',
    showTasks: false,
}
