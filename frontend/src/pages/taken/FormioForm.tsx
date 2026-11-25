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
import {useEffect, useRef} from 'react'
import {Formio} from 'formiojs'
import type {FormDefinition} from '@/pages/taken/taskFormDefinition'
import 'flatpickr/dist/flatpickr.min.css'

// The date picker's stylesheet ships with the bundle; FormIO would fetch it from its CDN, which the
// CSP blocks.
Formio.libraries['flatpickr-css'] = {ready: Promise.resolve()}

/** The live formiojs form, as far as the portal drives it. */
export interface FormioInstance {
    on: (event: string, callback: (...args: never[]) => void) => void
    submit: () => Promise<{data: Record<string, unknown>}>
    destroy: () => void
}

interface FormioFormProps {
    form: FormDefinition
    options: object
    onReady?: (form: FormioInstance) => void
}

/**
 * Mounts a form with formiojs 4, the renderer Valtimo uses, so a Valtimo form behaves the same in
 * the portal. A new form or options object rebuilds it.
 */
export function FormioForm({form, options, onReady}: FormioFormProps) {
    const element = useRef<HTMLDivElement>(null)
    const ready = useRef(onReady)
    useEffect(() => {
        ready.current = onReady
    }, [onReady])

    useEffect(() => {
        if (!element.current) return
        let cancelled = false
        let instance: FormioInstance | null = null
        Formio.createForm(element.current, form, options).then((created: FormioInstance) => {
            if (cancelled) {
                created.destroy()
                return
            }
            instance = created
            ready.current?.(created)
        })
        return () => {
            cancelled = true
            instance?.destroy()
        }
    }, [form, options])

    return <div ref={element} />
}
