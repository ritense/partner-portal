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
import type {TFunction} from 'i18next'
import {readCsrfToken, reauthenticate} from '@/api/mutator'

type ProgressCallback = (event: ProgressEvent) => void
type AbortRegistration = (abort: () => void) => void

export interface TaskFileService {
    uploadFile: (
        storage: string,
        file: File,
        name: string,
        dir: string,
        progress?: ProgressCallback,
        url?: string,
        options?: unknown,
        fileKey?: string,
        groupPermissions?: unknown,
        groupId?: unknown,
        started?: () => void,
        registerAbort?: AbortRegistration,
    ) => Promise<unknown>
    deleteFile: () => Promise<void>
    downloadFile: () => Promise<null>
}

const UPLOAD_ERRORS: Record<number, string> = {
    404: 'taken.detail.upload.gone',
    409: 'taken.detail.upload.notClaimed',
    413: 'taken.detail.upload.tooLarge',
    415: 'taken.detail.upload.wrongType',
}

/**
 * FormIO's file storage for a task: the bytes go to the BFF, which stages them for this task.
 * Removing a staged file only drops it from the form, and a staged file has no download.
 */
export function createTaskFileService(
    taskId: string,
    t: TFunction,
    onPendingChange: (pending: number) => void,
): TaskFileService {
    let pending = 0
    const track = (delta: number) => {
        pending += delta
        onPendingChange(pending)
    }

    return {
        uploadFile(
            _storage,
            file,
            _name,
            _dir,
            progress,
            _url,
            _options,
            _fileKey,
            _gp,
            _gid,
            started,
            registerAbort,
        ) {
            return new Promise((resolve, reject) => {
                const xhr = new XMLHttpRequest()
                const body = new FormData()
                body.append('file', file)
                xhr.open('POST', `/api/v1/tasks/${encodeURIComponent(taskId)}/files`)
                const csrf = readCsrfToken()
                if (csrf) xhr.setRequestHeader('X-XSRF-TOKEN', csrf)
                if (progress) xhr.upload.onprogress = progress
                xhr.onload = () => {
                    if (xhr.status >= 200 && xhr.status < 300) {
                        try {
                            resolve(JSON.parse(xhr.responseText))
                        } catch {
                            reject(t('taken.detail.upload.failed'))
                        }
                        return
                    }
                    if (xhr.status === 401) reauthenticate()
                    reject(t(UPLOAD_ERRORS[xhr.status] ?? 'taken.detail.upload.failed'))
                }
                xhr.onerror = () => reject(t('taken.detail.upload.failed'))
                xhr.onabort = () => reject({type: 'abort'})
                xhr.onloadend = () => track(-1)
                registerAbort?.(() => xhr.abort())
                track(1)
                if (started) queueMicrotask(started)
                xhr.send(body)
            })
        },
        deleteFile: () => Promise.resolve(),
        downloadFile: () => Promise.resolve(null),
    }
}
