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
import {ValtimoPluginSDK} from '@valtimo/plugin-sdk/frontend'

/**
 * The one line out of the sandboxed iframe: every request goes to Valtimo's frontend by
 * postMessage, which forwards it to the app's `/data` with the user's token attached. The paths
 * are the ones `ValtimoAppPublicController.route` dispatches on.
 */
export const sdk = new ValtimoPluginSDK()

export class AppError extends Error {
    readonly status: number

    constructor(message: string, status: number) {
        super(message)
        this.status = status
    }
}

async function unwrap<T>(result: Promise<{status: number; body: unknown}>): Promise<T> {
    const {status, body} = await result
    if (status >= 200 && status < 300) return body as T
    const message = (body as {error?: string} | null)?.error ?? `Fout ${status}`
    throw new AppError(message, status)
}

export const get = <T>(path: string, query?: Record<string, string>) => unwrap<T>(sdk.getPluginData(path, query))

export const post = <T>(path: string, body?: unknown) => unwrap<T>(sdk.postPluginData(path, body))

export interface AppDocument {
    resourceId: string
    naam: string
    bewerkbaar: boolean
    grootte: number
    datum?: string
    door?: string
}

export interface OpenedDocument {
    roomId: string
    seeded: boolean
    versie: number
}

export function base64ToBytes(value: string): Uint8Array {
    const binary = atob(value)
    const bytes = new Uint8Array(binary.length)
    for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i)
    return bytes
}

export function bytesToBase64(bytes: Uint8Array): string {
    let binary = ''
    for (let i = 0; i < bytes.length; i += 0x8000) {
        binary += String.fromCharCode(...bytes.subarray(i, i + 0x8000))
    }
    return btoa(binary)
}
