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
import {Link, useParams} from 'react-router-dom'
import {useTranslation} from 'react-i18next'
import {useQueryClient} from '@tanstack/react-query'
import {
    Button,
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
import {Add, Document} from '@carbon/react/icons'
import {downloadDocument, useCaseDocuments} from '@/api/documents'
import {getGetCaseDocumentsQueryKey} from '@/api/generated'
import type {CaseDocumentDto} from '@/api/generated/models/caseDocumentDto'
import {EmptyState} from '@/components/EmptyState'
import {ErrorState} from '@/components/ErrorState'
import {useToast} from '@/contexts/ToastContext'
import {documentTagType} from '@/pages/caseDetail/documentStatusTag'
import {UploadDocumentModal} from '@/pages/caseDetail/UploadDocumentModal'
import {formatDate} from '@/utils/formatDate'

interface TableCellShape {
    info: {header: string}
    value: unknown
}

/**
 * The Documenten tab: Valtimo's `relatedFiles` for this case, as the prototype's table.
 *
 * A `Bewerkbaar` row opens the collaborative editor and an `Alleen lezen` row downloads, which
 * is what the status column has been announcing since it was built. One consequence worth
 * stating: an editable file has no download affordance in this table any more. Its bytes are
 * still reachable — the endpoint is unchanged and the editor's own import uses it — but the
 * portal's answer to "give me this document" is now the live working copy rather than the file
 * Valtimo was last given, and those are not the same thing once somebody has typed.
 *
 * An upload does not splice the new row in by hand: it invalidates the query, so the table shows
 * the registry's answer — including who Valtimo recorded as the author and when — rather than a
 * local guess that could differ from the next refetch.
 *
 * The footer copy is not the mockup's. The drawn sentence promises a virus scan and
 * per-organisation sharing, and this stack does neither: files follow the case, and scanning
 * belongs to whoever owns the store — which, by design, is Valtimo. A sentence that gets read
 * aloud and then contradicted costs more than it buys.
 */
export function DocumentsTab() {
    const {t} = useTranslation()
    const {caseId = ''} = useParams()
    const {data, isLoading, error} = useCaseDocuments(caseId)
    const [downloadError, setDownloadError] = useState<string | null>(null)
    const [isUploadOpen, setUploadOpen] = useState(false)
    const queryClient = useQueryClient()
    // The first caller of the toast provider anywhere in the app: wired since the first slice,
    // unused until something could succeed or fail without changing the page.
    const {addToast} = useToast()

    const uploaded = (naam: string) => {
        setUploadOpen(false)
        void queryClient.invalidateQueries({queryKey: getGetCaseDocumentsQueryKey(caseId)})
        addToast({kind: 'success', title: t('caseDetail.documenten.upload.succeeded', {naam})})
    }

    const headers = [
        {key: 'naam', header: t('caseDetail.documenten.columns.naam')},
        {key: 'status', header: t('caseDetail.documenten.columns.status')},
        {key: 'versie', header: t('caseDetail.documenten.columns.versie')},
        {key: 'gewijzigdDoor', header: t('caseDetail.documenten.columns.gewijzigdDoor')},
        {key: 'datum', header: t('caseDetail.documenten.columns.datum')},
    ]

    if (error) {
        return (
            <ErrorState
                title={t('caseDetail.documenten.errorTitle')}
                description={t('caseDetail.errors.loadBody')}
            />
        )
    }

    if (isLoading || !data) {
        return (
            <DataTableSkeleton headers={headers} columnCount={5} rowCount={4} showHeader={false} />
        )
    }

    const documents = data.documents
    const byId = new Map<string, CaseDocumentDto>(documents.map((doc) => [doc.resourceId, doc]))
    const tableRows = documents.map((doc) => ({
        id: doc.resourceId,
        naam: doc.naam,
        status: doc.editable
            ? t('caseDetail.documenten.status.editable')
            : t('caseDetail.documenten.status.readonly'),
        versie: doc.versie === 'concept' ? t('caseDetail.documenten.conceptVersion') : doc.versie,
        gewijzigdDoor: doc.gewijzigdDoor || '—',
        datum: doc.datum ? formatDate(doc.datum) : '—',
    }))

    const download = (doc: CaseDocumentDto) => {
        setDownloadError(null)
        downloadDocument(caseId, doc.resourceId, doc.naam).catch((err: unknown) => {
            setDownloadError(err instanceof Error ? err.message : t('caseDetail.documenten.downloadError'))
        })
    }

    const renderCell = (cell: TableCellShape, original: CaseDocumentDto | undefined) => {
        if (cell.info.header === 'naam' && original) {
            return (
                <span className="documents-tab__name">
                    <Document size={16} />
                    {original.editable ? (
                        // An editable row opens the collaborative editor; everything else is a
                        // download. That is what the status column has been announcing since
                        // Phase 2 — the portal can open this file, so clicking it does.
                        <Link
                            className="documents-tab__link"
                            to={`/dossiers/${caseId}/documenten/${original.resourceId}`}
                        >
                            {original.naam}
                        </Link>
                    ) : (
                        <button
                            type="button"
                            className="documents-tab__link"
                            onClick={() => download(original)}
                        >
                            {original.naam}
                        </button>
                    )}
                </span>
            )
        }
        if (cell.info.header === 'status' && original) {
            return (
                <Tag type={documentTagType(original.editable)} size="sm">
                    {cell.value as string}
                </Tag>
            )
        }
        return cell.value as string
    }

    return (
        <div className="documents-tab">
            <div className="documents-tab__heading">
                <h2>{t('caseDetail.documenten.title')}</h2>
                <Button kind="primary" size="md" renderIcon={Add} onClick={() => setUploadOpen(true)}>
                    {t('caseDetail.documenten.add')}
                </Button>
            </div>

            <div className="documents-tab__card">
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
                                <div className="documents-tab__empty">
                                    <EmptyState title={t('caseDetail.documenten.empty')} />
                                </div>
                            )}
                        </TableContainer>
                    )}
                </DataTable>
            </div>

            {downloadError && (
                <p className="documents-tab__error" role="alert">
                    {downloadError}
                </p>
            )}

            <p className="documents-tab__note">{t('caseDetail.documenten.note')}</p>

            {isUploadOpen && (
                <UploadDocumentModal
                    caseId={caseId}
                    onClose={() => setUploadOpen(false)}
                    onUploaded={uploaded}
                />
            )}
        </div>
    )
}
