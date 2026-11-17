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
import {useSearchParams} from 'react-router-dom'
import {useTranslation} from 'react-i18next'
import {
    DataTable,
    DataTableSkeleton,
    Table,
    TableBody,
    TableCell,
    TableContainer,
    TableHead,
    TableHeader,
    TableRow,
    Tag,
} from '@carbon/react'
import {useTaskList, type TaskListFilters} from '@/api/tasks'
import type {TaskRowDto} from '@/api/generated/models/taskRowDto'
import {taskStatus} from '@/pages/taken/taskStatus'
import {EmptyState} from '@/components/EmptyState'
import {ErrorState} from '@/components/ErrorState'
import {formatDate} from '@/utils/formatDate'

/** The URL's `status`: absent is the default, Open; `alle` asks for both. */
function statusFilter(param: string | null): TaskListFilters['status'] {
    if (param === 'alle') return undefined
    if (param === 'afgerond') return 'afgerond'
    return 'open'
}

interface TableCellShape {
    info: {header: string}
    value: unknown
}

export function TakenPage() {
    const {t} = useTranslation()
    const [params] = useSearchParams()

    const status = statusFilter(params.get('status'))
    const soort = params.get('soort') ?? undefined
    const voor = params.get('voor') ?? undefined
    const filters = useMemo(() => ({status, soort, voor}), [status, soort, voor])
    const {data, isLoading, error} = useTaskList(filters)

    const headers = [
        {key: 'naam', header: t('taken.columns.taak')},
        {key: 'dossier', header: t('taken.columns.dossier')},
        {key: 'voor', header: t('taken.columns.voor')},
        {key: 'uiterlijk', header: t('taken.columns.uiterlijk')},
        {key: 'status', header: t('taken.columns.status')},
    ]

    const renderCell = (cell: TableCellShape, row: TaskRowDto) => {
        switch (cell.info.header) {
            case 'dossier':
                return (
                    <>
                        <div>{row.dossier.naam}</div>
                        <div className="taken-page__muted">{row.dossier.zaaknummer}</div>
                    </>
                )
            case 'uiterlijk':
                if (row.afgerondOp) {
                    return t('taken.afgerondOp', {datum: formatDate(row.afgerondOp)})
                }
                return row.uiterlijk ? formatDate(row.uiterlijk) : '—'
            case 'status': {
                const {key, tagType} = taskStatus(row)
                return (
                    <>
                        <Tag type={tagType} size="sm">
                            {t(`taken.status.${key}`)}
                        </Tag>
                        {row.assignee && (
                            <div className="taken-page__muted">
                                {t('taken.opgepaktDoor', {naam: row.assignee})}
                            </div>
                        )}
                    </>
                )
            }
            default:
                return cell.value as string
        }
    }

    const body = () => {
        if (error) {
            return <ErrorState title={t('taken.error.title')} description={t('taken.error.body')} />
        }
        if (isLoading || !data) {
            return (
                <DataTableSkeleton
                    headers={headers}
                    columnCount={headers.length}
                    rowCount={4}
                    showHeader={false}
                    showToolbar={false}
                />
            )
        }

        // Afgerond rows come from the case audit and carry no task id.
        const keyed = data.rows.map((row, index) => ({key: row.id ?? `afgerond-${index}`, row}))
        const byKey = new Map(keyed.map(({key, row}) => [key, row]))
        const tableRows = keyed.map(({key, row}) => ({
            id: key,
            naam: row.naam,
            dossier: row.dossier.naam,
            voor: row.voor ?? '—',
            uiterlijk: row.uiterlijk ?? '',
            status: row.status,
        }))

        return (
            <>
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
                                        const original = byKey.get(row.id)!
                                        return (
                                            <TableRow key={key} {...rowProps}>
                                                {row.cells.map((cell) => (
                                                    <TableCell key={cell.id}>
                                                        {renderCell(cell, original)}
                                                    </TableCell>
                                                ))}
                                            </TableRow>
                                        )
                                    })}
                                </TableBody>
                            </Table>
                            {tableRows.length === 0 && (
                                <div className="taken-page__empty">
                                    <EmptyState
                                        title={t(
                                            status === 'open' ? 'taken.emptyOpen' : 'taken.empty',
                                        )}
                                    />
                                </div>
                            )}
                        </TableContainer>
                    )}
                </DataTable>
                <p className="taken-page__count">{t('taken.count', {count: data.totalCount})}</p>
            </>
        )
    }

    return (
        <div className="taken-page">
            <h1>{t('taken.title')}</h1>
            <div className="taken-page__card">{body()}</div>
        </div>
    )
}
