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
import type {ComponentProps} from 'react'
import {Link} from 'react-router-dom'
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
import {Add, Document, Download, View} from '@carbon/react/icons'
import {downloadDocument, previewDocument, useCaseDocuments} from '@/api/documents'
import {getGetCaseDocumentsQueryKey} from '@/api/generated'
import type {CaseDocumentDto} from '@/api/generated/models/caseDocumentDto'
import {EmptyState} from '@/components/EmptyState'
import {ErrorState} from '@/components/ErrorState'
import {useToast} from '@/contexts/ToastContext'
import {documentTagType} from '@/pages/case-detail/documentStatusTag'
import {UploadDocumentModal} from '@/pages/case-detail/UploadDocumentModal'
import {formatDate} from '@/utils/formatDate'

/**
 * Laid out inside the table's scroll container, the download tooltip is clipped by it. `autoAlign`
 * switches Carbon's popover to floating-ui with `position: fixed` plus flip and shift, which
 * escapes that clip and keeps the tooltip in the viewport.
 *
 * Spread rather than written as a prop because Carbon implements it — it is in `Button`'s
 * propTypes and its runtime destructuring — but omits it from `Button.d.ts`.
 */
const AUTO_ALIGN = {autoAlign: true} as Partial<ComponentProps<typeof Button>>

interface TableCellShape {
    info: {header: string}
    value: unknown
}

/**
 * The case id comes down as a prop, not from `useParams`: this is a tab inside `CaseDetailPage`
 * now rather than its own route, so the id it must use is the one the page already resolved.
 */
interface DocumentsTabProps {
    caseId: string
}

/**
 * The Documenten tab: Valtimo's `relatedFiles` for this case.
 *
 * Clicking a `Bewerkbaar` row opens the collaborative editor and an `Alleen lezen` row downloads,
 * so every row also carries an explicit download button: what the name does differs per row, and
 * "give me the file" should not.
 *
 * For an edited document that download is the *stored* file, which is the upload until somebody
 * runs `Versie vastleggen` — the live working copy only exists as a CRDT log until then, and
 * nothing on the server can serialize it. The tooltip names it as the stored file and the note
 * under the table explains the consequence, which is a sentence rather than a tooltip's job.
 */
export function DocumentsTab({caseId}: DocumentsTabProps) {
    const {t} = useTranslation()
    const {data, isLoading, error} = useCaseDocuments(caseId)
    const [downloadError, setDownloadError] = useState<string | null>(null)
    const [isUploadOpen, setUploadOpen] = useState(false)
    const queryClient = useQueryClient()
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
            <DataTableSkeleton headers={headers} columnCount={6} rowCount={4} showHeader={false} />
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

    const preview = (doc: CaseDocumentDto) => {
        setDownloadError(null)
        previewDocument(caseId, doc.resourceId).catch((err: unknown) => {
            setDownloadError(err instanceof Error ? err.message : t('caseDetail.documenten.previewError'))
        })
    }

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
                        <Link
                            className="documents-tab__link"
                            title={original.naam}
                            to={`/dossiers/${caseId}/documenten/${original.resourceId}`}
                        >
                            {original.naam}
                        </Link>
                    ) : (
                        <button
                            type="button"
                            className="documents-tab__link"
                            title={original.naam}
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
                                        {/* The actions column is headerless, as Carbon's own
                                            overflow-menu column is: the icon carries its label. */}
                                        <TableHeader
                                            className="documents-tab__actions"
                                            aria-label={t('caseDetail.documenten.columns.acties')}
                                        />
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
                                                <TableCell className="documents-tab__actions">
                                                    {original && (
                                                        <Button
                                                            kind="ghost"
                                                            size="sm"
                                                            hasIconOnly
                                                            renderIcon={View}
                                                            tooltipPosition="left"
                                                            {...AUTO_ALIGN}
                                                            iconDescription={t('caseDetail.documenten.preview', {
                                                                naam: original.naam,
                                                            })}
                                                            onClick={() => preview(original)}
                                                        />
                                                    )}
                                                    {original && (
                                                        <Button
                                                            kind="ghost"
                                                            size="sm"
                                                            hasIconOnly
                                                            renderIcon={Download}
                                                            tooltipPosition="left"
                                                            {...AUTO_ALIGN}
                                                            iconDescription={t(
                                                                original.editable
                                                                    ? 'caseDetail.documenten.downloadStored'
                                                                    : 'caseDetail.documenten.download',
                                                                {naam: original.naam},
                                                            )}
                                                            onClick={() => download(original)}
                                                        />
                                                    )}
                                                </TableCell>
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
