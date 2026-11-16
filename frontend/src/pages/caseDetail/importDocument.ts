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
import mammoth from 'mammoth'

/**
 * A stored file, turned into HTML the editor can ingest — in the browser, because the server
 * never parses document content. That is not an oversight: it is the same property that lets a
 * Kotlin backend relay a CRDT it cannot read.
 *
 * mammoth is semantic rather than visual. It maps Word's `Heading 1` to an `<h1>` instead of
 * copying the font, size and colour, so an imported document arrives looking like the rest of
 * the portal rather than like Word. For this feature that is the desired behaviour, not a
 * limitation — and it is also the honest thing to say in the UI copy, because tables, headers,
 * footers and page layout do not survive.
 */
export async function documentToHtml(file: Blob, fileName: string): Promise<string> {
    const extension = fileName.split('.').pop()?.toLowerCase() ?? ''

    if (extension === 'docx') {
        const {value} = await mammoth.convertToHtml({arrayBuffer: await file.arrayBuffer()})
        return value
    }

    const text = await file.text()
    // An .html file is already the editor's own language; anything else editable here is plain
    // text, and the paragraph breaks are the only structure it has.
    if (extension === 'html' || extension === 'htm') return text
    return text
        .split(/\r?\n\s*\r?\n/)
        .map((paragraph) => `<p>${escapeHtml(paragraph.trim())}</p>`)
        .join('')
}

function escapeHtml(value: string): string {
    return value
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
}
