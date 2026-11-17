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
import moment from 'moment'
import 'moment/dist/locale/nl'
import i18n from '@/i18n'

// Mirrors Valtimo 13's widget value converters so a field reads the same in the portal as in
// Valtimo's own case view, including its rule that any falsy value shows as '-'.

export interface DisplayProperties {
    type?: string
    hideWhenEmpty?: boolean
    format?: string
    digitsInfo?: string
    currencyCode?: string
    display?: string
    values?: Record<string, string>
    enum?: Record<string, string> | string[]
    linkText?: string
}

export type FormattedValue = string | {href: string; text: string}

export const EMPTY = '-'
const LOCALE = 'nl-NL'

function digits(info: string | undefined, fallback: string): Intl.NumberFormatOptions {
    const match = /^(\d+)?\.((\d+)(-(\d+))?)?$/.exec(info ?? fallback) ?? /^(\d+)?\.((\d+)(-(\d+))?)?$/.exec(fallback)!
    const minimumIntegerDigits = match[1] ? Number(match[1]) : 1
    const minimumFractionDigits = match[3] ? Number(match[3]) : 0
    const maximumFractionDigits = match[5] ? Number(match[5]) : Math.max(minimumFractionDigits, 3)
    return {minimumIntegerDigits, minimumFractionDigits, maximumFractionDigits}
}

function toNumber(value: unknown): number {
    const number = typeof value === 'number' ? value : Number(String(value))
    if (Number.isNaN(number)) throw new Error('not a number')
    return number
}

function formatDate(value: unknown, format: string | undefined, fallback: string): string {
    const parsed = moment(value as moment.MomentInput)
    const date = parsed.isValid() ? parsed : moment(value as string, fallback)
    return date.locale('nl').format(format || fallback)
}

function formatCurrency(value: unknown, props: DisplayProperties): string {
    const currency = props.currencyCode ?? 'EUR'
    const display = props.display ?? 'symbol'
    const currencyDisplay = display === 'code' ? 'code' : display === 'symbol-narrow' ? 'narrowSymbol' : 'symbol'
    const options = {style: 'currency', currency, currencyDisplay, ...digits(props.digitsInfo, '1.2-2')} as const
    const formatted = new Intl.NumberFormat(LOCALE, options).format(toNumber(value))
    if (['code', 'symbol', 'symbol-narrow'].includes(display)) return formatted
    // Angular treats any other `display` string as the literal to show in place of the symbol.
    const symbol = new Intl.NumberFormat(LOCALE, {style: 'currency', currency})
        .formatToParts(0)
        .find((part) => part.type === 'currency')?.value
    return symbol ? formatted.replace(symbol, display) : formatted
}

function formatBoolean(value: unknown, props: DisplayProperties): string {
    if (value === null || value === undefined) return EMPTY
    const labels = props.enum
    if (Array.isArray(labels) && labels.length > 1) {
        return value ? labels[0] || i18n.t('caseDetail.widgets.yes') : labels[1] || i18n.t('caseDetail.widgets.no')
    }
    if (labels && typeof labels === 'object' && !Array.isArray(labels)) {
        const first = Object.keys(labels)[0]
        return value ? first || i18n.t('caseDetail.widgets.yes') : labels[first] || i18n.t('caseDetail.widgets.no')
    }
    if (typeof value !== 'boolean') return i18n.t('caseDetail.widgets.invalidValue')
    return value ? i18n.t('caseDetail.widgets.yes') : i18n.t('caseDetail.widgets.no')
}

function formatLink(value: unknown, props: DisplayProperties): FormattedValue {
    if (!value) return EMPTY
    const href = String(value)
    const text = props.linkText ?? href
    // Valtimo builds the anchor as raw HTML; the portal only links schemes that cannot run script.
    return /^(https?:|mailto:)/i.test(href) ? {href, text} : text
}

function formatText(value: unknown): string {
    if (!value) return EMPTY
    if (Array.isArray(value) && typeof value[0] === 'string') return value.join(', ')
    return typeof value === 'object' ? JSON.stringify(value) : String(value)
}

export function formatValue(value: unknown, props: DisplayProperties = {}): FormattedValue {
    try {
        switch (props.type) {
            case 'boolean':
                return formatBoolean(value, props)
            case 'date':
                return value ? formatDate(value, props.format, 'DD-MM-YYYY') : EMPTY
            case 'datetime':
                return value ? formatDate(value, props.format, 'DD-MM-YYYY, HH:mm:ss') : EMPTY
            case 'enum':
                return value ? ((props.values ?? props.enum) as Record<string, string> | undefined)?.[String(value)] ?? String(value) : EMPTY
            case 'number':
                return value ? new Intl.NumberFormat(LOCALE, digits(props.digitsInfo, '1.0-3')).format(toNumber(value)) : EMPTY
            case 'percent': {
                if (!value) return EMPTY
                const number = props.digitsInfo ? toNumber(value) / 100 : toNumber(value)
                return new Intl.NumberFormat(LOCALE, {style: 'percent', ...digits(props.digitsInfo, '1.0-0')}).format(number)
            }
            case 'currency':
                return value ? formatCurrency(value, props) : EMPTY
            case 'link':
                return formatLink(value, props)
            default:
                return formatText(value)
        }
    } catch {
        return i18n.t('caseDetail.widgets.invalidValue')
    }
}

/** Valtimo hides a field only when asked to and its converted value came out empty. */
export function isHidden(formatted: FormattedValue, props: DisplayProperties = {}): boolean {
    return Boolean(props.hideWhenEmpty) && (formatted === EMPTY || formatted === '')
}
