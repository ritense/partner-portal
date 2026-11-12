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
import {Button} from '@carbon/react'

interface EmptyStateAction {
    label: string
    onClick: () => void
    icon?: React.ComponentType<{size?: number}>
    kind?: 'primary' | 'secondary' | 'tertiary' | 'ghost'
}

interface EmptyStateProps {
    /** Decorative illustration rendered above the heading. */
    illustration?: ReactNode
    /** Short headline describing the empty result. */
    title: string
    /** Optional supporting copy that explains what to do next. */
    description?: ReactNode
    /** Optional call-to-action rendered as a primary button. */
    action?: EmptyStateAction
}

/**
 * A reusable empty state: an optional illustration, a headline, optional supporting copy and
 * an optional call-to-action. Used wherever a list or table has no results to show.
 */
export function EmptyState({illustration, title, description, action}: EmptyStateProps) {
    return (
        <div className="empty-state" role="status">
            {illustration && <div className="empty-state__illustration">{illustration}</div>}
            <h3 className="empty-state__title">{title}</h3>
            {description && <p className="empty-state__desc">{description}</p>}
            {action && (
                <Button kind={action.kind ?? 'primary'} size="md" renderIcon={action.icon} onClick={action.onClick}>
                    {action.label}
                </Button>
            )}
        </div>
    )
}
