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
import {useTranslation} from 'react-i18next'
import type {TFunction} from 'i18next'
import {Locked} from '@carbon/react/icons'
import type {FormCompartmentDto} from '@/api/generated/models/formCompartmentDto'

interface LockedCompartmentProps {
    compartment: FormCompartmentDto
}

/**
 * A compartment this browser does not join: another party's (`none`), or the reader's own section
 * in a sequential round whose turn has not come (`wait`). Naming the owner is deliberate: the
 * Betrokken line above already does, so it conceals nothing.
 */
export function LockedCompartment({compartment}: LockedCompartmentProps) {
    const {t} = useTranslation()

    return (
        <section className="form-compartment form-compartment--locked">
            <header className="form-compartment__header">
                <h3>
                    <Locked aria-hidden="true" />
                    {compartment.titel}
                </h3>
            </header>
            <p className="form-compartment__locked-note">{note(compartment, t)}</p>
        </section>
    )
}

function note(compartment: FormCompartmentDto, t: TFunction): string {
    if (compartment.access === 'wait') return t('caseDetail.risicoduiding.waiting')
    return compartment.eigenaar
        ? t('caseDetail.risicoduiding.locked', {eigenaar: compartment.eigenaar})
        : t('caseDetail.risicoduiding.lockedUnknown')
}
