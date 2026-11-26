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
import {useEffect, useState} from 'react'
import {useTranslation} from 'react-i18next'
import {Button, FileUploaderButton, InlineLoading} from '@carbon/react'
import {Download, TrashCan} from '@carbon/react/icons'
import * as Y from 'yjs'
import {downloadDocument, MAX_UPLOAD_BYTES} from '@/api/documents'
import type {FormFile} from '@/api/forms'
import {uploadFormFile} from '@/api/forms'
import type {FormVeldDto} from '@/api/generated/models/formVeldDto'

interface FilesFieldProps {
    caseId: string
    formKey: string
    compartmentKey: string
    veld: FormVeldDto
    values: Y.Map<unknown>
    /** The document's own value, shown only while the room holds no entry for this field at all. */
    fallback: unknown
    readOnly: boolean
}

/**
 * A FormIO `file` component, as a form tab draws it.
 *
 * The bytes go to the BFF, which puts them on the case and answers with the entry; that entry is
 * then pushed into the room's shared value, so the file appears for everyone else in the section
 * at the same moment every other edit does. A `Y.Array` of plain objects rather than `Y.Map`s:
 * nothing here is edited in place — a file is added or it is removed — and two writers adding at
 * once should end with two files, which is exactly what a sequence type gives.
 *
 * Removing an entry removes it from the *field*, not from the case: the file stays in Valtimo's
 * registry and in the Documenten tab, where it was attached when it was uploaded. That is the
 * same trade the task form makes, and it is what lets a co-editor open a file the moment it is
 * listed — the portal's download refuses a resource that is not on the case.
 */
export function FilesField({
    caseId,
    formKey,
    compartmentKey,
    veld,
    values,
    fallback,
    readOnly,
}: FilesFieldProps) {
    const {t} = useTranslation()
    const {entries, list} = useFiles(values, veld.key, fallback)
    const [busy, setBusy] = useState(false)
    const [error, setError] = useState<string | null>(null)

    const add = async (file: File | undefined) => {
        if (!file || !list) return
        setError(null)
        if (file.size > MAX_UPLOAD_BYTES) {
            setError(t('caseDetail.risicoduiding.files.tooLarge', {max: MAX_UPLOAD_BYTES / 1024 / 1024}))
            return
        }

        setBusy(true)
        try {
            const uploaded = await uploadFormFile(caseId, formKey, compartmentKey, veld.key, file)
            list.push([{...uploaded}])
        } catch (failure: unknown) {
            setError(failure instanceof Error ? failure.message : t('caseDetail.risicoduiding.files.failed'))
        } finally {
            setBusy(false)
        }
    }

    // By resource id rather than by the row's position: the list drawn here has had anything
    // unrecognisable filtered out of it, and every upload registers its own resource, so the id is
    // the one thing that identifies a row in the array itself.
    const remove = (file: FormFile) => {
        const at = list?.toArray().findIndex((entry) => isFile(entry) && entry.resourceId === file.resourceId)
        if (list && at !== undefined && at >= 0) list.delete(at, 1)
    }

    const download = async (file: FormFile) => {
        setError(null)
        try {
            await downloadDocument(caseId, file.resourceId, file.naam)
        } catch {
            setError(t('caseDetail.documenten.downloadError'))
        }
    }

    return (
        <div className="files-field">
            <span className="files-field__label">{veld.label}</span>

            {entries.length === 0 ? (
                <p className="files-field__empty">{t('caseDetail.risicoduiding.files.empty')}</p>
            ) : (
                <ul className="files-field__list">
                    {entries.map((file, index) => (
                        <li key={`${file.resourceId}-${index}`} className="files-field__item">
                            <span className="files-field__name">{file.naam}</span>
                            <span className="files-field__size">{formatSize(file.grootte)}</span>
                            <Button
                                kind="ghost"
                                size="sm"
                                hasIconOnly
                                renderIcon={Download}
                                iconDescription={t('caseDetail.risicoduiding.files.download', {naam: file.naam})}
                                onClick={() => void download(file)}
                            />
                            {!readOnly && list && (
                                <Button
                                    kind="ghost"
                                    size="sm"
                                    hasIconOnly
                                    renderIcon={TrashCan}
                                    iconDescription={t('caseDetail.risicoduiding.files.remove', {naam: file.naam})}
                                    onClick={() => remove(file)}
                                />
                            )}
                        </li>
                    ))}
                </ul>
            )}

            {!readOnly && list && !busy && (
                <FileUploaderButton
                    // Advisory only: the form's own `filePattern` is what the BFF enforces, and
                    // this is the same list told to the picker.
                    accept={veld.extensies.map((extension) => `.${extension}`)}
                    buttonKind="tertiary"
                    disableLabelChanges
                    labelText={t('caseDetail.risicoduiding.files.add')}
                    multiple={false}
                    name={`files-${veld.key}`}
                    size="sm"
                    onChange={(event) => void add((event.target as HTMLInputElement).files?.[0])}
                />
            )}
            {busy && <InlineLoading description={t('caseDetail.risicoduiding.files.uploading')} />}

            {/* Said here rather than discovered later: a bijlage is on the dossier as well as in
                the field, and taking it out of the field leaves it there. */}
            {!readOnly && list && <p className="files-field__note">{t('caseDetail.risicoduiding.files.note')}</p>}

            {error && (
                <p className="files-field__error" role="alert">
                    {error}
                </p>
            )}
        </div>
    )
}

/**
 * The entries to draw and, when the room holds one, the array to write into. Until a writer has
 * seeded the room there is no array — the document's own value is shown instead, exactly as a
 * text field shows its fallback.
 */
function useFiles(
    values: Y.Map<unknown>,
    key: string,
    fallback: unknown,
): {entries: FormFile[]; list: Y.Array<FormFile> | undefined} {
    // A `Y.Array` mutates in place and React compares by identity, so the revision counter is what
    // redraws the list — the same bookkeeping RowsField does.
    const [, setRevision] = useState(0)

    useEffect(() => {
        const bump = () => setRevision((previous) => previous + 1)
        values.observeDeep(bump)
        return () => values.unobserveDeep(bump)
    }, [values, key])

    const entry = values.get(key)
    const list = entry instanceof Y.Array ? (entry as Y.Array<FormFile>) : undefined
    if (list) return {entries: list.toArray().filter(isFile), list}
    return {entries: (Array.isArray(fallback) ? fallback : []).filter(isFile), list: undefined}
}

function isFile(value: unknown): value is FormFile {
    return typeof value === 'object' && value !== null && typeof (value as FormFile).resourceId === 'string'
}

/** kB rather than KiB, and the separator Dutch uses — the Documenten tab shows no size at all. */
function formatSize(bytes: number): string {
    const kilobytes = Math.max(1, Math.round(bytes / 1000))
    return kilobytes < 1000
        ? `${kilobytes} kB`
        : `${(kilobytes / 1000).toFixed(1).replace('.', ',')} MB`
}
