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
import {lazy, Suspense} from 'react'
import {SkeletonText} from '@carbon/react'

const TaskForm = lazy(() =>
    import('@/pages/taken/TaskForm').then((module) => ({default: module.TaskForm})),
)

/** A Valtimo Form.io widget's prefilled form, read-only; Form.io loads only when such a widget shows. */
export function FormioWidget({definition}: {definition: string}) {
    return (
        <Suspense fallback={<SkeletonText paragraph lineCount={3} />}>
            <TaskForm definition={definition} readOnly />
        </Suspense>
    )
}
