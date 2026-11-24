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
import {useCallback, useEffect, useMemo, useRef, useState} from 'react'
import {useTranslation} from 'react-i18next'
import {SkeletonText} from '@carbon/react'
import {postPluginData} from '@/api/pluginTabs'

/**
 * The plugin's own ceiling on a reported height, mirrored here so a bundle that miscalculates
 * cannot grow the page without bound. The SDK clamps to the same number before it reports.
 */
const MAX_FRAME_HEIGHT = 20_000

/** Something to show before the first `resize` arrives, and the floor afterwards. */
const INITIAL_FRAME_HEIGHT = 480

/**
 * How long after the frame's `load` to keep waiting for `ready` before showing it anyway. The
 * plugin emits `ready` once it has accepted our `init`, so a silence here means the handshake
 * did not complete — most likely the plugin host does not list this origin in its
 * `frontendOrigins`, which it says so in the console. Whatever the cause, the plugin draws its
 * own error state, and that is more useful to look at than a skeleton that never resolves.
 */
const READY_TIMEOUT_MS = 8_000

interface PluginIframeProps {
    /** Browser-facing, from Valtimo. The frame loads straight from the plugin host. */
    bundleUrl: string
    /** Valtimo's `context` object as raw JSON, forwarded into `init` unchanged. */
    context: string
    /** The tab's name, so the frame is not an unlabelled region for a screen reader. */
    title: string
    /** Where the frame's own calls are relayed: the BFF re-checks both on every one of them. */
    caseId: string
    tabKey: string
}

interface PluginMessage {
    source?: unknown
    event?: unknown
    payload?: Record<string, unknown>
}

/**
 * The portal's half of Valtimo's host↔plugin `postMessage` contract, for one bundle.
 *
 * The frame is sandboxed `allow-scripts allow-forms` and deliberately **without**
 * `allow-same-origin` — the same attribute Valtimo's own `external-plugin-iframe` uses. The frame
 * therefore sits at an opaque origin: it cannot reach this app's session, its cookies or its DOM,
 * and every capability it has arrives through this bridge.
 *
 * Two consequences of that opaque origin decide how the messages are checked, and both were read
 * out of the shipped implementations rather than assumed:
 *
 * - **`init` is posted to `'*'`, not to the bundle's origin.** `postMessage` drops a targeted
 *   message when the receiving document's origin is opaque, so targeting it — which reads as the
 *   stricter choice — would mean the plugin never initialises at all. Valtimo's own host posts
 *   `'*'` for exactly this reason. Nothing sensitive rides along: `init` carries `{context, theme,
 *   locale}` and no token. The token never enters the frame — the parent proxies every call and
 *   attaches it server-side.
 * - **Inbound messages are matched on the sending window, not on `event.origin`**, which is the
 *   string `"null"` for an opaque origin and so can never equal the bundle's. `event.source ===
 *   iframe.contentWindow` is the check that actually binds a message to this frame.
 *
 * The plugin pins its parent origin to whoever sends the first accepted `init` and ignores
 * everything else afterwards, so this app's real origin is what it replies to.
 *
 * `proxyRequest` is where the conversation actually moves. The frame holds no credential, so each
 * request it emits is posted to the BFF, which re-checks the case, mints a user token through
 * Valtimo with the partner's own session and calls the plugin host with it. Two things about that
 * branch are deliberate: a `gzac` request is **answered with a 501** rather than dropped, because
 * the SDK holds one promise per `correlationId` and a dropped request is a spinner that never
 * stops; and the plugin's own status comes back as a status rather than as a thrown error,
 * because a refusal the plugin can explain is worth more than one the portal invents.
 */
export function PluginIframe({bundleUrl, context, title, caseId, tabKey}: PluginIframeProps) {
    const {t} = useTranslation()
    const frame = useRef<HTMLIFrameElement>(null)
    const [height, setHeight] = useState(INITIAL_FRAME_HEIGHT)
    const [ready, setReady] = useState(false)

    // Valtimo's shape, carried as raw JSON precisely so the portal does not model it. A context
    // that will not parse is not worth failing the tab over — the plugin reads its own fields
    // out of it and says what it is missing.
    const initContext = useMemo(() => {
        try {
            return JSON.parse(context) as Record<string, unknown>
        } catch {
            return {}
        }
    }, [context])

    const post = useCallback((event: string, payload: Record<string, unknown>) => {
        frame.current?.contentWindow?.postMessage({source: 'valtimo-host', event, payload}, '*')
    }, [])

    useEffect(() => {
        const onMessage = (message: MessageEvent) => {
            const data = message.data as PluginMessage | null
            if (!data || typeof data !== 'object' || data.source !== 'valtimo-plugin') {
                return
            }
            // The only binding check available: an opaque-origin frame has no origin to compare.
            if (!frame.current?.contentWindow || message.source !== frame.current.contentWindow) {
                return
            }

            const payload = data.payload ?? {}
            switch (data.event) {
                case 'ready':
                    setReady(true)
                    return
                case 'resize': {
                    const reported = payload.height
                    if (typeof reported !== 'number' || !Number.isFinite(reported) || reported <= 0) {
                        return
                    }
                    setHeight(Math.min(Math.ceil(reported), MAX_FRAME_HEIGHT))
                    return
                }
                case 'proxyRequest': {
                    const correlationId = payload.correlationId
                    // Every branch answers. The SDK holds one unresolved promise per
                    // correlationId, so a silently ignored request is a spinner inside the plugin
                    // that never stops — where an answered one draws the plugin's own message.
                    if (payload.target === 'gzac') {
                        // Valtimo's own host proxies these with the user token it holds in the
                        // browser. This one does not hold a token at all, by design, and a BFF
                        // route that forwarded arbitrary Valtimo paths on a plugin's say-so is
                        // the one thing this relay is shaped to avoid. The Ruggespraak case-tab
                        // bundle never takes this branch; a future bundle would, and should be
                        // told so rather than left waiting.
                        post('proxyResponse', {
                            correlationId,
                            status: 501,
                            error: 'direct GZAC calls are not proxied by the Partnerportaal',
                        })
                        return
                    }
                    postPluginData(caseId, tabKey, {
                        method: String(payload.method ?? 'GET'),
                        path: String(payload.path ?? ''),
                        query: payload.query,
                        body: payload.body,
                    }).then(
                        (answer) =>
                            post('proxyResponse', {
                                correlationId,
                                status: answer.status,
                                body: answer.body,
                            }),
                        (error: unknown) =>
                            post('proxyResponse', {
                                correlationId,
                                status: 0,
                                error: error instanceof Error ? error.message : String(error),
                            }),
                    )
                    return
                }
                default:
                    // submitTask, configurationChanged, offerPanel, withdrawPanel: surfaces this
                    // tab does not have. Ignoring them is the whole handling.
                    return
            }
        }

        window.addEventListener('message', onMessage)
        return () => window.removeEventListener('message', onMessage)
    }, [caseId, post, tabKey])

    const onLoad = useCallback(() => {
        post('init', {context: initContext, theme: 'white', locale: 'nl'})
        window.setTimeout(() => setReady(true), READY_TIMEOUT_MS)
    }, [initContext, post])

    return (
        <div className="plugin-frame">
            <iframe
                ref={frame}
                src={bundleUrl}
                title={title}
                onLoad={onLoad}
                sandbox="allow-scripts allow-forms"
                className="plugin-frame__iframe"
                style={{height: `${height}px`}}
            />
            {!ready && (
                <div className="plugin-frame__loading" role="status" aria-label={t('caseDetail.plugin.loading')}>
                    <SkeletonText heading width="40%" />
                    <SkeletonText paragraph lineCount={4} />
                </div>
            )}
        </div>
    )
}
