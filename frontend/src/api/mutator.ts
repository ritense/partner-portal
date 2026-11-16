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

// Every non-2xx body the backend emits is the structured `ErrorResponseDto { message }`
// (rendered centrally by AppExceptionHandler). Unwrap that `message` here so the whole app
// throws human-readable errors. A body that isn't JSON with a string `message` is returned
// as-is.
function extractErrorMessage(body: string): string {
    try {
        const parsed = JSON.parse(body) as {message?: unknown}
        if (typeof parsed.message === 'string') return parsed.message
    } catch {
        /* not JSON — fall through and surface the raw body */
    }
    return body
}

/**
 * Reads the status this module bolts onto the Error it throws below. Pages branch on it to tell
 * "you may not see this" apart from "something broke" — the first is a sentence about
 * permission, the second is an apology.
 */
export function errorStatus(error: unknown): number | undefined {
    return typeof error === 'object' && error !== null && 'status' in error
        ? (error as {status?: number}).status
        : undefined
}

/**
 * The CSRF token Spring writes to a readable cookie on every response. It is read here per
 * request rather than cached: logging in rotates it, and logging out clears it.
 *
 * The cookie name and the header below are `CookieCsrfTokenRepository.withHttpOnlyFalse()`'s
 * defaults, which is why neither is configured on either side.
 */
export function readCsrfToken(): string | undefined {
    const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]*)/)
    return match ? decodeURIComponent(match[1]) : undefined
}

/**
 * The app's one answer to "this session is over": start the authorization-code flow again.
 *
 * There is no client-side auth state to clear — the browser holds no token, only an httpOnly
 * session cookie — so re-authenticating is a navigation and nothing else. Keycloak's own SSO
 * cookie usually makes it invisible: the user lands back on the page they were on.
 *
 * Exported because the WebSocket needs it too. The relay closes a socket whose user can no longer
 * be proved with 4401, which is this same event arriving over a different transport, and it
 * deserves the same answer rather than an error message the user cannot act on.
 */
export function reauthenticate(): void {
    window.location.href = '/oauth2/authorization/keycloak'
}

// The methods Spring Security does not check, matching its own list exactly.
const SAFE_METHODS = new Set(['GET', 'HEAD', 'OPTIONS', 'TRACE'])

export async function customFetch<T>(
    url: string,
    options?: RequestInit
): Promise<T> {
    // CSRF is on from the first write endpoint (documents). A missing token is left missing
    // rather than failed here: the backend's 403 is the honest answer, and inventing an error
    // in the browser would hide a cookie that genuinely never arrived.
    const method = (options?.method ?? 'GET').toUpperCase()
    const csrfToken = SAFE_METHODS.has(method) ? undefined : readCsrfToken()

    const headers: Record<string, string> = {
        ...(options?.body instanceof FormData ? {} : {'Content-Type': 'application/json'}),
        ...(csrfToken ? {'X-XSRF-TOKEN': csrfToken} : {}),
        ...(options?.headers as Record<string, string> | undefined),
    }

    // The browser holds no token. The BFF keeps the end user's access token server-side and
    // attaches it to Valtimo calls; all we carry here is the httpOnly session cookie.
    const response = await fetch(url, {
        ...options,
        headers,
        credentials: 'include',
    })

    // The backend answers an expired/missing session on /api/** with 401 rather than a 302
    // to Keycloak, precisely so this branch can fire instead of fetch() silently following a
    // redirect it cannot complete and failing to parse the resulting HTML as JSON.
    if (response.status === 401) {
        reauthenticate()
        // Never resolves; the navigation takes over.
        return new Promise<T>(() => {})
    }

    if (!response.ok) {
        const errorBody = await response.text()
        const message = extractErrorMessage(errorBody) || `${response.status} ${response.statusText}`
        // Keep the HTTP status on the error so callers can branch on it.
        throw Object.assign(new Error(message), {status: response.status})
    }

    // Handle binary responses (e.g., file exports)
    const contentType = response.headers.get('content-type')
    if (contentType?.includes('application/octet-stream')) {
        const data = await response.blob()
        return {
            data,
            status: response.status,
            headers: response.headers,
        } as T
    }

    // Handle empty responses
    const text = await response.text()
    const data = text ? JSON.parse(text) : null

    // Return in the format Orval expects: { data, status, headers }
    return {
        data,
        status: response.status,
        headers: response.headers,
    } as T
}
