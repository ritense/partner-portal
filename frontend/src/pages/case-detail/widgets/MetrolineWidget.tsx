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
import type {ComponentType} from 'react'
import {useTranslation} from 'react-i18next'
import {Toggletip, ToggletipButton, ToggletipContent} from '@carbon/react'
import {CheckmarkOutline, CircleDash, Incomplete, Information} from '@carbon/react/icons'
import type {MetrolineStep, MetrolineStepState} from '@/pages/case-detail/widgets/metroline'

const ICONS: Record<MetrolineStepState, ComponentType<{size?: number}>> = {
    current: Incomplete,
    complete: CheckmarkOutline,
    incomplete: CircleDash,
}

export function MetrolineWidget({steps, vertical}: {steps: MetrolineStep[]; vertical: boolean}) {
    const {t} = useTranslation()

    if (steps.length === 0) {
        return <p className="widget-card__notice">{t('caseDetail.widgets.noResults')}</p>
    }

    return (
        <div className={`metroline-widget${vertical ? ' metroline-widget--vertical' : ''}`}>
            <ul
                className={`cds--progress ${vertical ? 'cds--progress--vertical' : 'cds--progress--space-equal'}`}
            >
                {steps.map((step, index) => {
                    const Icon = ICONS[step.state]
                    return (
                        <li
                            key={index}
                            className={`cds--progress-step cds--progress-step--${step.state}`}
                        >
                            <div
                                className="cds--progress-step-button cds--progress-step-button--unclickable"
                                title={step.title}
                            >
                                <Icon size={16} />
                                <div className="cds--progress-text metroline-widget__text">
                                    <div className="metroline-widget__label-row">
                                        <p className="cds--progress-label">{step.title}</p>
                                        {step.label && (
                                            <Toggletip align="bottom" autoAlign>
                                                <ToggletipButton
                                                    className="metroline-widget__info"
                                                    label={t(
                                                        'caseDetail.widgets.metroline.moreInfo',
                                                    )}
                                                >
                                                    <Information size={16} />
                                                </ToggletipButton>
                                                <ToggletipContent>
                                                    <p>{step.label}</p>
                                                </ToggletipContent>
                                            </Toggletip>
                                        )}
                                    </div>
                                    {step.date && (
                                        <p className="cds--progress-optional">{step.date}</p>
                                    )}
                                </div>
                                <span className="cds--assistive-text">
                                    {t(`caseDetail.widgets.metroline.${step.state}`)}
                                </span>
                                <span className="cds--progress-line" />
                            </div>
                        </li>
                    )
                })}
            </ul>
        </div>
    )
}
