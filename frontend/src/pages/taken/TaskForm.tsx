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
import {useMemo} from 'react'
import {Form} from '@formio/react'
import {Utils, type Webform} from '@formio/js'
import {formioNl} from '@/pages/taken/formioNl'
import {parseTaskForm} from '@/pages/taken/taskFormDefinition'
import type {TaskFileService} from '@/pages/taken/taskFileService'
import '@/styles/formio.scss'

Utils.Evaluator.noeval = true;

interface TaskFormProps {
    /** The prefilled FormIO definition as the backend forwards it: a JSON string. */
    definition: string
    readOnly: boolean
    /** The live form, for the page's own buttons to validate and submit. */
    onReady?: (form: Webform) => void
    /** Where the form's file fields upload to; absent on a read-only form. */
    fileService?: TaskFileService
}

/** A task's Valtimo FormIO form, rendered by `@formio/js` in the portal's own styling. */
export function TaskForm({definition, readOnly, onReady, fileService}: TaskFormProps) {
    const form = useMemo(() => parseTaskForm(definition), [definition])
    // A new options object rebuilds the form, so it changes only with the read-only state.
    const options = useMemo(
        () => ({readOnly, noAlerts: true, language: 'nl', i18n: {nl: formioNl}, fileService}),
        [readOnly, fileService],
    )

    if (!form) return null
    return (
        <div className={readOnly ? 'task-form task-form--read-only' : 'task-form'}>
            <Form
                key={readOnly ? 'read' : 'edit'}
                src={form}
                options={options}
                onFormReady={onReady}
            />
        </div>
    )
}
