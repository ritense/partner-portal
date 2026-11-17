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
import {useEffect, useMemo, useState} from 'react'
import {Link, useLocation, useNavigate, useSearchParams} from 'react-router-dom'
import {useTranslation} from 'react-i18next'
import {
    Checkbox,
    DataTable,
    DataTableSkeleton,
    Dropdown,
    Table,
    TableBody,
    TableCell,
    TableContainer,
    TableHead,
    TableHeader,
    TableRow,
    Tag,
    TextInput,
} from '@carbon/react'
import {useCaseList} from '@/api/cases'
import type {CaseRowDto} from '@/api/generated/models/caseRowDto'
import {carbonTagType} from '@/pages/dossiers/statusTag'
import {EmptyState} from '@/components/EmptyState'

// A debounce on the free-text search so the BFF isn't hit on every keystroke.
const SEARCH_DEBOUNCE_MS = 300

// Raw ISO-8601 -> dd/mm/yyyy, matching the prototype. Local time is fine for a POC: the
// backend sends an instant, and "today" reads the same for every persona in the demo.
function formatDate(iso: string): string {
    const d = new Date(iso)
    if (Number.isNaN(d.getTime())) return '—'
    const day = String(d.getDate()).padStart(2, '0')
    const month = String(d.getMonth() + 1).padStart(2, '0')
    const year = d.getFullYear()
    return `${day}/${month}/${year}`
}

const ALL = '' // Sentinel for "no filter selected" in both Dropdowns.

interface TableCellShape {
    info: {header: string}
    value: unknown
}

/**
 * Status renders as a coloured tag whose title and colour both come from Valtimo's
 * internal-status configuration, so the status vocabulary stays runtime-configurable. Naam links
 * to the case detail page, carrying the current list URL as `from` so the detail Dossiers crumb
 * returns to the same filtered list.
 */
function renderCell(cell: TableCellShape, original: CaseRowDto | undefined, from: string) {
    if (cell.info.header === 'status' && original?.status) {
        return (
            <Tag type={carbonTagType(original.status.color)} size="sm">
                {original.status.title}
            </Tag>
        )
    }
    if (cell.info.header === 'naam') {
        if (!original) return cell.value as string
        return (
            <Link
                to={`/dossiers/${original.id}`}
                state={{from}}
                className="dossiers-page__name"
                onClick={(e) => e.stopPropagation()}
            >
                {cell.value as string}
            </Link>
        )
    }
    return cell.value as string
}

export function DossiersPage() {
    const {t} = useTranslation()
    const [params, setParams] = useSearchParams()
    const location = useLocation()
    const navigate = useNavigate()

    // The list URL, filters included, handed to each row link so Back from detail restores it.
    const from = `${location.pathname}${location.search}`

    // Filter state lives in the URL query string and is passed straight to useCaseList, so
    // the BFF does the filtering and the back button restores the previous selection.
    const soort = params.get('soort') ?? undefined
    const status = params.get('status') ?? undefined
    const onlyOpenTasks = params.get('onlyOpenTasks') === 'true' || undefined
    const q = params.get('q') ?? undefined

    const filters = useMemo(
        () => ({soort, status, onlyOpenTasks, q}),
        [soort, status, onlyOpenTasks, q],
    )
    const {data, isLoading} = useCaseList(filters)

    // The search box is debounced locally before it reaches the URL (and so the backend);
    // every other filter updates the URL immediately.
    const [searchInput, setSearchInput] = useState(q ?? '')
    useEffect(() => setSearchInput(q ?? ''), [q])

    useEffect(() => {
        const timer = setTimeout(() => {
            if ((q ?? '') === searchInput) return
            setParams(
                (prev) => {
                    const next = new URLSearchParams(prev)
                    if (searchInput) next.set('q', searchInput)
                    else next.delete('q')
                    return next
                },
                {replace: true},
            )
        }, SEARCH_DEBOUNCE_MS)
        return () => clearTimeout(timer)
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [searchInput])

    const setFilterParam = (key: string, value: string | undefined) => {
        setParams((prev) => {
            const next = new URLSearchParams(prev)
            if (value) next.set(key, value)
            else next.delete(key)
            return next
        })
    }

    const headers = [
        {key: 'naam', header: t('dossiers.columns.naam')},
        {key: 'zaaknummer', header: t('dossiers.columns.zaaknummer')},
        {key: 'soort', header: t('dossiers.columns.soort')},
        {key: 'status', header: t('dossiers.columns.status')},
        {key: 'openTaskCount', header: t('dossiers.columns.openTaken')},
        {key: 'bijgewerkt', header: t('dossiers.columns.bijgewerkt')},
    ]

    if (isLoading || !data) {
        return (
            <DataTableSkeleton headers={headers} columnCount={6} rowCount={5} showHeader={false} />
        )
    }

    const byId = new Map<string, CaseRowDto>(data.rows.map((row) => [row.id, row]))
    const tableRows = data.rows.map((row) => ({
        id: row.id,
        naam: row.naam,
        zaaknummer: row.zaaknummer,
        soort: row.soort,
        status: row.status?.title ?? '—',
        openTaskCount: row.openTaskCount,
        bijgewerkt: formatDate(row.bijgewerkt),
    }))

    return (
        <div className="dossiers-page">
            <h1>{t('dossiers.title')}</h1>

            <div className="dossiers-page__filters">
                <Dropdown
                    id="dossiers-filter-soort"
                    titleText={t('dossiers.filters.soort')}
                    label={t('dossiers.filters.soortAll')}
                    items={[ALL, ...data.soortOptions]}
                    itemToString={(item) => (item ? item : t('dossiers.filters.soortAll'))}
                    selectedItem={soort ?? ALL}
                    onChange={({selectedItem}) =>
                        setFilterParam('soort', selectedItem || undefined)
                    }
                />
                <Dropdown
                    id="dossiers-filter-status"
                    titleText={t('dossiers.filters.status')}
                    label={t('dossiers.filters.statusAll')}
                    items={[ALL, ...data.statusOptions.map((s) => s.key)]}
                    itemToString={(item) => {
                        if (!item) return t('dossiers.filters.statusAll')
                        return data.statusOptions.find((s) => s.key === item)?.title ?? item
                    }}
                    selectedItem={status ?? ALL}
                    onChange={({selectedItem}) =>
                        setFilterParam('status', selectedItem || undefined)
                    }
                />
                <Checkbox
                    id="dossiers-filter-only-open-tasks"
                    labelText={t('dossiers.filters.onlyOpenTasks')}
                    checked={onlyOpenTasks === true}
                    onChange={(_evt, {checked}) =>
                        setFilterParam('onlyOpenTasks', checked ? 'true' : undefined)
                    }
                />
            </div>

            <div className="dossiers-page__search">
                <TextInput
                    id="dossiers-search"
                    labelText={t('dossiers.filters.search')}
                    placeholder={t('dossiers.filters.searchPlaceholder')}
                    value={searchInput}
                    onChange={(evt) => setSearchInput(evt.target.value)}
                />
            </div>

            <div className="dossiers-page__card">
                <DataTable rows={tableRows} headers={headers}>
                    {({rows, headers: dataHeaders, getTableProps, getHeaderProps, getRowProps}) => (
                        <TableContainer>
                            <Table {...getTableProps()}>
                                <TableHead>
                                    <TableRow>
                                        {dataHeaders.map((header) => {
                                            const {key, ...headerProps} = getHeaderProps({header})
                                            return (
                                                <TableHeader key={key} {...headerProps}>
                                                    {header.header}
                                                </TableHeader>
                                            )
                                        })}
                                    </TableRow>
                                </TableHead>
                                <TableBody>
                                    {rows.map((row) => {
                                        const {key, ...rowProps} = getRowProps({row})
                                        const original = byId.get(row.id)
                                        return (
                                            <TableRow
                                                key={key}
                                                {...rowProps}
                                                className="dossiers-page__row"
                                                onClick={() =>
                                                    navigate(`/dossiers/${row.id}`, {
                                                        state: {from},
                                                    })
                                                }
                                            >
                                                {row.cells.map((cell) => (
                                                    <TableCell key={cell.id}>
                                                        {renderCell(cell, original, from)}
                                                    </TableCell>
                                                ))}
                                            </TableRow>
                                        )
                                    })}
                                </TableBody>
                            </Table>
                            {tableRows.length === 0 && (
                                <div className="dossiers-page__empty">
                                    <EmptyState title={t('dossiers.empty')} />
                                </div>
                            )}
                        </TableContainer>
                    )}
                </DataTable>

                <p className="dossiers-page__count">
                    {t('dossiers.count', {count: data.totalCount})}
                </p>
            </div>
        </div>
    )
}
