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
import {Component, type ErrorInfo, type ReactNode} from 'react'
import {withTranslation, type WithTranslation} from 'react-i18next'
import {Button} from '@carbon/react'
import {ErrorState} from '@/components/ErrorState'

interface ErrorBoundaryProps extends WithTranslation {
    children: ReactNode
}

interface ErrorBoundaryState {
    error: Error | undefined
}

// React unmounts the whole root on an uncaught render error, which is a blank page rather than a
// broken panel. Only a class component can catch one.
class Boundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
    state: ErrorBoundaryState = {error: undefined}

    static getDerivedStateFromError(error: Error): ErrorBoundaryState {
        return {error}
    }

    componentDidCatch(error: Error, info: ErrorInfo) {
        console.error('Onverwachte fout in de weergave', error, info.componentStack)
    }

    render() {
        const {t, children} = this.props
        if (!this.state.error) return children

        return (
            <ErrorState
                title={t('errors.renderTitle')}
                description={
                    <>
                        {t('errors.renderBody')}
                        <Button kind="tertiary" size="sm" onClick={() => this.setState({error: undefined})}>
                            {t('errors.renderRetry')}
                        </Button>
                    </>
                }
            />
        )
    }
}

export const ErrorBoundary = withTranslation()(Boundary)
