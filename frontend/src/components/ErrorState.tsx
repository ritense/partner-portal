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
import type {ReactNode} from 'react'

interface ErrorStateProps {
    /** What went wrong, in the user's terms rather than the server's. */
    title: string
    /** Optional supporting copy — what they can do about it. */
    description?: ReactNode
}

/**
 * What a failed request renders. `role="alert"` rather than `EmptyState`'s `role="status"`: a
 * refused page is an interruption, not information.
 */
export function ErrorState({title, description}: ErrorStateProps) {
    return (
        <div className="error-state" role="alert">
            <h3 className="error-state__title">{title}</h3>
            {description && <p className="error-state__desc">{description}</p>}
        </div>
    )
}
