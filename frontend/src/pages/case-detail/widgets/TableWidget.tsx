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
import {Table, TableBody, TableCell, TableHead, TableHeader, TableRow} from '@carbon/react'
import {FieldValue} from '@/pages/case-detail/widgets/FieldsWidget'
import {formatValue, type DisplayProperties} from '@/pages/case-detail/widgets/formatValue'
import {PageNotice} from '@/pages/case-detail/widgets/PageNotice'
import type {WidgetPage} from '@/pages/case-detail/widgets/page'

export interface TableColumn {
    key: string
    title: string
    displayProperties?: DisplayProperties
}

interface TableWidgetProps {
    columns: TableColumn[]
    firstColumnAsTitle: boolean
    page: WidgetPage
}

export function TableWidget({columns, firstColumnAsTitle, page}: TableWidgetProps) {
    const rows = page.content as Record<string, unknown>[]
    return (
        <>
            {rows.length > 0 && (
                <div className="table-widget">
                    <Table size="sm">
                        <TableHead>
                            <TableRow>
                                {columns.map((column) => (
                                    <TableHeader key={column.key}>{column.title}</TableHeader>
                                ))}
                            </TableRow>
                        </TableHead>
                        <TableBody>
                            {rows.map((row, index) => (
                                <TableRow key={index}>
                                    {columns.map((column, columnIndex) => (
                                        <TableCell
                                            key={column.key}
                                            className={firstColumnAsTitle && columnIndex === 0 ? 'table-widget__title' : undefined}
                                        >
                                            <FieldValue value={formatValue(row?.[column.key], column.displayProperties)} />
                                        </TableCell>
                                    ))}
                                </TableRow>
                            ))}
                        </TableBody>
                    </Table>
                </div>
            )}
            <PageNotice page={page} />
        </>
    )
}
