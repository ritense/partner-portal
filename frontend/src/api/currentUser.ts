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
import {useGetCurrentUser} from '@/api/generated'

export interface CurrentUser {
    username: string
    displayName: string
    organisation: string | null
}

export interface CurrentUserResult {
    user: CurrentUser | null
    isLoading: boolean
}

/**
 * The signed-in partner's identity, from `GET /api/v1/me`. The BFF derives it straight from
 * the OIDC session — there is no client-side token to decode, unlike a resource-server SPA.
 */
export function useCurrentUser(): CurrentUserResult {
    const query = useGetCurrentUser()

    return useMemo(() => {
        const dto = query.data?.status === 200 ? query.data.data : undefined
        return {
            user: dto
                ? {
                    username: dto.username,
                    displayName: dto.displayName,
                    organisation: dto.organisation ?? null,
                }
                : null,
            isLoading: query.isLoading,
        }
    }, [query.data, query.isLoading])
}
