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
import {useQueryClient} from '@tanstack/react-query'
import {
    getGetCaseTasksQueryKey,
    getGetCasesQueryKey,
    getGetTaskQueryKey,
    getGetTasksQueryKey,
    useClaimTask,
    useSubmitTask,
    useGetCaseTasks,
    useGetTask,
    useGetTasks,
} from '@/api/generated'
import type {CaseTasksDto} from '@/api/generated/models/caseTasksDto'
import type {TaskDetailDto} from '@/api/generated/models/taskDetailDto'
import type {TaskListDto} from '@/api/generated/models/taskListDto'

export interface TaskListFilters {
    status?: 'open' | 'afgerond'
    soort?: string
    voor?: string
}

export interface TaskListResult {
    data: TaskListDto | undefined
    isLoading: boolean
    error: unknown
}

export function useTaskList(filters: TaskListFilters = {}): TaskListResult {
    const query = useGetTasks(filters)

    return useMemo(
        () => ({
            data: query.data?.status === 200 ? query.data.data : undefined,
            isLoading: query.isLoading,
            error: query.error,
        }),
        [query.data, query.isLoading, query.error],
    )
}

export interface TaskDetailResult {
    data: TaskDetailDto | undefined
    isLoading: boolean
    /** Unknown, completed and someone else's: the backend answers all three with one 404. */
    notFound: boolean
    error: unknown
}

export function useTaskDetail(taskId: string): TaskDetailResult {
    const query = useGetTask(taskId, {
        query: {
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

export interface CaseTasksResult {
    data: CaseTasksDto | undefined
    isLoading: boolean
    error: unknown
}

export function useCaseTasks(caseId: string): CaseTasksResult {
    const query = useGetCaseTasks(caseId)

    return useMemo(
        () => ({
            data: query.data?.status === 200 ? query.data.data : undefined,
            isLoading: query.isLoading,
            error: query.error,
        }),
        [query.data, query.isLoading, query.error],
    )
}

export function useClaimTaskAction(taskId: string, caseId: string | undefined) {
    const queryClient = useQueryClient()
    const taskKey = getGetTaskQueryKey(taskId)

    return useClaimTask({
        mutation: {
            onSuccess: (response) => {
                queryClient.setQueryData(taskKey, response)
                void queryClient.invalidateQueries({queryKey: getGetTasksQueryKey()})
                void queryClient.invalidateQueries({queryKey: getGetCasesQueryKey()})
                if (caseId) {
                    void queryClient.invalidateQueries({queryKey: getGetCaseTasksQueryKey(caseId)})
                }
            },
            onError: (error) => {
                if ((error as unknown as {status?: number}).status === 409) {
                    void queryClient.invalidateQueries({queryKey: taskKey})
                }
            },
        },
    })
}

export function useSubmitTaskAction(taskId: string, caseId: string | undefined) {
    const queryClient = useQueryClient()

    return useSubmitTask({
        mutation: {
            onSuccess: () => {
                queryClient.removeQueries({queryKey: getGetTaskQueryKey(taskId)})
                void queryClient.invalidateQueries({queryKey: getGetTasksQueryKey()})
                void queryClient.invalidateQueries({queryKey: getGetCasesQueryKey()})
                if (caseId) {
                    void queryClient.invalidateQueries({queryKey: getGetCaseTasksQueryKey(caseId)})
                }
            },
        },
    })
}
