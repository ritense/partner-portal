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
import {useMemo} from 'react'
import {useGetCasePluginTab} from '@/api/generated'
import type {PluginTabDto} from '@/api/generated/models/pluginTabDto'

export interface PluginTabResult {
    data: PluginTabDto | undefined
    isLoading: boolean
    /** A case or tab the partner may not see is indistinguishable from a missing one: both 404. */
    notFound: boolean
    error: unknown
}

/**
 * Where one external-plugin tab's iframe points, from the BFF rather than composed here — the
 * portal does not know the plugin host's address and should not learn it.
 *
 * Wrapped like `useCaseWidgetTab`: a 404 is the neutral answer for a tab the partner may not see,
 * surfaced as `notFound` and never retried, and `enabled` keeps an inactive tab from fetching.
 */
export function usePluginTab(caseId: string, tabKey: string, enabled: boolean): PluginTabResult {
    const query = useGetCasePluginTab(caseId, tabKey, {
        query: {
            enabled,
            retry: (failureCount, error) =>
                (error as unknown as {status?: number} | null)?.status !== 404 && failureCount < 1,
        },
    })

    return useMemo(() => {
        const status = (query.error as unknown as {status?: number} | null)?.status
        return {
            data: query.data?.status === 200 ? query.data.data : undefined,
            isLoading: query.isLoading,
            notFound: status === 404,
            error: query.error,
        }
    }, [query.data, query.isLoading, query.error])
}
