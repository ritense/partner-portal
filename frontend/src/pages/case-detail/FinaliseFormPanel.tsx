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
import {useState} from 'react'
import {useTranslation} from 'react-i18next'
import {Button} from '@carbon/react'
import type {CaseFormDto} from '@/api/generated/models/caseFormDto'
import type {FormCompartmentDto} from '@/api/generated/models/formCompartmentDto'

interface FinaliseFormPanelProps {
    form: CaseFormDto
    title: string
    onFinalise: () => Promise<void>
}

export function FinaliseFormPanel({form, title, onFinalise}: FinaliseFormPanelProps) {
    const {t} = useTranslation()
    const [busy, setBusy] = useState(false)
    const [failed, setFailed] = useState(false)

    const open = outstandingSections(form.compartments)

    const run = () => {
        setBusy(true)
        setFailed(false)
        onFinalise()
            .catch(() => setFailed(true))
            .finally(() => setBusy(false))
    }

    return (
        <section className="finalise-form">
            <h3>{t('caseDetail.risicoduiding.finalise.title', {titel: title})}</h3>
            <p className="finalise-form__state" role="status">
                {open.length === 0
                    ? t('caseDetail.risicoduiding.finalise.readyToGo')
                    : t('caseDetail.risicoduiding.finalise.outstanding', {secties: open.join(', ')})}
            </p>

            <div className="finalise-form__actions">
                <Button kind="primary" size="md" disabled={busy || open.length > 0} onClick={run}>
                    {t('caseDetail.risicoduiding.finalise.action')}
                </Button>
                <span className="finalise-form__hint">{t('caseDetail.risicoduiding.finalise.hint')}</span>
            </div>

            {failed && (
                <p className="finalise-form__error" role="alert">
                    {t('caseDetail.risicoduiding.finalise.failed')}
                </p>
            )}
        </section>
    )
}

/** The server asks this too and is the authority; here it only lets the button say why it is off. */
function outstandingSections(compartments: FormCompartmentDto[]): string[] {
    return compartments
        .filter((compartment) => Boolean(compartment.eigenaar) && !compartment.readyOn)
        .map((compartment) => compartment.titel)
}
