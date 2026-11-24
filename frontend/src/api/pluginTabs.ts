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
import {postCasePluginTabData, useGetCasePluginTab} from '@/api/generated'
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

/** What the plugin's frame asked for, as its SDK composed it. */
export interface PluginDataRequest {
    method: string
    path: string
    /** The SDK's own shapes, which the portal forwards and does not model. */
    query?: unknown
    body?: unknown
}

/** What it gets back: the plugin's own status, and its body parsed. */
export interface PluginDataAnswer {
    status: number
    body: unknown
}

/**
 * One call the plugin's frame wanted to make, relayed through the BFF.
 *
 * The frame holds no credential — it is sandboxed at an opaque origin — so this is where the
 * call acquires one: the BFF checks the case, mints a user token through Valtimo with the
 * partner's own session, and hands it to the plugin host. The token never enters the browser.
 *
 * `status` is the *plugin's*, not the relay's: a 200 from the BFF means the call arrived, and
 * what the plugin answered is inside. The SDK resolves on any status and rejects only on an
 * `error`, so a refusal must come back as a status rather than a thrown error.
 */
export async function postPluginData(
    caseId: string,
    tabKey: string,
    request: PluginDataRequest,
): Promise<PluginDataAnswer> {
    const response = await postCasePluginTabData(caseId, tabKey, {
        method: request.method,
        path: request.path,
        // Raw JSON across the wire, the way `PluginTabDto.context` travels: the portal carries
        // the plugin's shapes without learning any of them. An absent one stays absent — the
        // plugin's handlers read `query` and `body` as the SDK sent them, which is nothing at all
        // for a plain GET.
        query: request.query === undefined ? undefined : JSON.stringify(request.query),
        body: request.body === undefined ? undefined : JSON.stringify(request.body),
    })
    if (response.status !== 200) {
        throw Object.assign(new Error(response.data.message), {status: response.status})
    }
    return {status: response.data.status, body: parseBody(response.data.body)}
}

/**
 * The same reading Valtimo's own iframe host does: JSON when it parses, the raw text when it
 * does not, `null` when there is nothing. The plugin reads `body.error` off this, so handing it
 * an unparsed string would turn every plugin-side refusal into a blank message.
 */
function parseBody(raw: string): unknown {
    if (!raw) {
        return null
    }
    try {
        return JSON.parse(raw)
    } catch {
        return raw
    }
}
