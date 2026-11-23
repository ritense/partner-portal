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
import {useEffect, useRef, useState} from 'react'
import {InlineNotification, SkeletonText} from '@carbon/react'
import * as pdfjs from 'pdfjs-dist'
import * as pdfjsWorker from 'pdfjs-dist/build/pdf.worker.mjs'

// The tab runs on an opaque origin, which may not start a worker from the app's URL, and Chrome
// refuses its own PDF viewer in a sandboxed frame. So pdf.js draws the pages itself, with its
// worker code on the main thread: pdf.js uses `globalThis.pdfjsWorker` when it finds one.
;(globalThis as unknown as {pdfjsWorker: unknown}).pdfjsWorker = pdfjsWorker

/** Every page of [data] as a canvas, scaled to the width of the tab. */
export function PdfView({data}: {data: Uint8Array}) {
    const container = useRef<HTMLDivElement>(null)
    const [error, setError] = useState<string>()
    const [loading, setLoading] = useState(true)

    useEffect(() => {
        let cancelled = false
        const target = container.current
        if (!target) return
        target.replaceChildren()
        void (async () => {
            try {
                const pdf = await pdfjs.getDocument({data: data.slice()}).promise
                for (let number = 1; number <= pdf.numPages && !cancelled; number++) {
                    const page = await pdf.getPage(number)
                    const unscaled = page.getViewport({scale: 1})
                    const scale = Math.min(1.5, (target.clientWidth || 900) / unscaled.width)
                    const viewport = page.getViewport({scale: scale * window.devicePixelRatio})
                    const canvas = document.createElement('canvas')
                    canvas.width = viewport.width
                    canvas.height = viewport.height
                    canvas.style.width = `${viewport.width / window.devicePixelRatio}px`
                    canvas.className = 'valtimo-app__page'
                    target.appendChild(canvas)
                    await page.render({canvas, viewport}).promise
                }
            } catch (e: unknown) {
                if (!cancelled) setError(e instanceof Error ? e.message : 'De PDF kon niet worden getoond.')
            } finally {
                if (!cancelled) setLoading(false)
            }
        })()
        return () => {
            cancelled = true
        }
    }, [data])

    return (
        <>
            {error && <InlineNotification kind="error" title="Voorbeeld" subtitle={error} hideCloseButton lowContrast />}
            {loading && <SkeletonText paragraph lineCount={6} />}
            <div ref={container} className="valtimo-app__pages" />
        </>
    )
}
