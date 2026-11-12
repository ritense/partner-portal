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
import {useState, useCallback, useMemo, useEffect, useRef} from 'react'
import {ToastNotification} from '@carbon/react'
import {ToastContext} from '@/contexts/ToastContext'
import type {Toast} from '@/contexts/ToastContext'

const TOAST_TIMEOUT = 5000

export function ToastProvider({children}: {children: React.ReactNode}) {
    const [toasts, setToasts] = useState<Toast[]>([])
    const timersRef = useRef<Map<string, ReturnType<typeof setTimeout>>>(new Map())

    const removeToast = useCallback((id: string) => {
        setToasts((prev) => prev.filter((t) => t.id !== id))
        const timer = timersRef.current.get(id)
        if (timer) {
            clearTimeout(timer)
            timersRef.current.delete(id)
        }
    }, [])

    const addToast = useCallback((toast: Omit<Toast, 'id'>) => {
        const id = crypto.randomUUID()
        setToasts((prev) => [...prev, {...toast, id}])
        const timer = setTimeout(() => removeToast(id), TOAST_TIMEOUT)
        timersRef.current.set(id, timer)
    }, [removeToast])

    useEffect(() => {
        const timers = timersRef.current
        return () => {
            timers.forEach((timer) => clearTimeout(timer))
        }
    }, [])

    const value = useMemo(() => ({addToast}), [addToast])

    return (
        <ToastContext.Provider value={value}>
            {children}
            <div className="toast-container">
                {toasts.map((toast) => (
                    <ToastNotification
                        key={toast.id}
                        kind={toast.kind}
                        title={toast.title}
                        subtitle={toast.subtitle}
                        onClose={() => { removeToast(toast.id); return false }}
                        lowContrast
                    />
                ))}
            </div>
        </ToastContext.Provider>
    )
}
