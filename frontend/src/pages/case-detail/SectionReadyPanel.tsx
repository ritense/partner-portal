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
import {CheckmarkFilled} from '@carbon/react/icons'
import type {FormCompartmentDto} from '@/api/generated/models/formCompartmentDto'
import {formatDate} from '@/utils/formatDate'

interface SectionReadyPanelProps {
    compartment: FormCompartmentDto
    disabled: boolean
    onMark: () => Promise<void>
    onWithdraw: () => Promise<void>
}

/**
 * Gereed is a signal, not a lock: the section stays editable either way, and withdrawing is open
 * to everyone who may write it rather than to the author alone.
 */
export function SectionReadyPanel({
    compartment,
    disabled,
    onMark,
    onWithdraw,
}: SectionReadyPanelProps) {
    const {t} = useTranslation()
    const [busy, setBusy] = useState(false)
    const [failed, setFailed] = useState(false)

    const ready = Boolean(compartment.readyOn)

    const run = (action: () => Promise<void>) => {
        setBusy(true)
        setFailed(false)
        action()
            .catch(() => setFailed(true))
            .finally(() => setBusy(false))
    }

    return (
        <div className="section-ready">
            <p className="section-ready__state" role="status">
                {ready && <CheckmarkFilled aria-hidden="true" />}
                {ready ? readyLabel(compartment, t) : t('caseDetail.risicoduiding.ready.open')}
            </p>

            <div className="section-ready__actions">
                <Button
                    kind={ready ? 'ghost' : 'primary'}
                    size="md"
                    disabled={disabled || busy}
                    onClick={() => run(ready ? onWithdraw : onMark)}
                >
                    {ready
                        ? t('caseDetail.risicoduiding.ready.withdraw')
                        : t('caseDetail.risicoduiding.ready.mark')}
                </Button>
                <span className="section-ready__hint">{t('caseDetail.risicoduiding.ready.hint')}</span>
            </div>

            {failed && (
                <p className="section-ready__error" role="alert">
                    {t('caseDetail.risicoduiding.ready.failed')}
                </p>
            )}
        </div>
    )
}

function readyLabel(
    compartment: FormCompartmentDto,
    t: (key: string, options: Record<string, string>) => string,
): string {
    const datum = formatDate(compartment.readyOn ?? '')
    return compartment.readyDoor
        ? t('caseDetail.risicoduiding.ready.marked', {door: compartment.readyDoor, datum})
        : t('caseDetail.risicoduiding.ready.markedUnknown', {datum})
}
