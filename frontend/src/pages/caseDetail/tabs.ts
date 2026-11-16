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

/**
 * The six tabs of the case detail screen, in the prototype's order, declared once: `routes.tsx`
 * turns each into a sub-route and `CaseDetailPage` turns each into a Carbon `Tab`. A tab is a
 * path segment, which is what makes the breadcrumb honest and the back button behave.
 *
 * Only Documenten is built. The other five render the same placeholder treatment the five
 * unbuilt nav routes already use — rendering all six keeps the screen recognisably the one that
 * was designed, and a tab that is honestly empty asks no questions.
 */
export interface CaseDetailTab {
    segment: string
    labelKey: string
}

export const CASE_DETAIL_TABS: CaseDetailTab[] = [
    {segment: 'gegevens', labelKey: 'caseDetail.tabs.gegevens'},
    {segment: 'voortgang', labelKey: 'caseDetail.tabs.voortgang'},
    {segment: 'formulieren', labelKey: 'caseDetail.tabs.formulieren'},
    {segment: 'documenten', labelKey: 'caseDetail.tabs.documenten'},
    {segment: 'taken', labelKey: 'caseDetail.tabs.taken'},
    {segment: 'gesprek', labelKey: 'caseDetail.tabs.gesprek'},
]

/** Where `/dossiers/:caseId` lands: the only tab with anything in it. */
export const DEFAULT_CASE_DETAIL_TAB = 'documenten'
