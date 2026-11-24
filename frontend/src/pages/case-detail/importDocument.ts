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
 * never parses document content.
 *
 * mammoth is semantic rather than visual: Word's `Heading 1` becomes an `<h1>` rather than a
 * font and size, so tables, headers, footers and page layout do not survive. The UI copy says so.
 */
export async function documentToHtml(file: Blob, fileName: string): Promise<string> {
    const extension = fileName.split('.').pop()?.toLowerCase() ?? ''

    if (extension === 'docx') {
        // Word writes underline as a run property rather than a style, and mammoth drops it by
        // default because underlining means too many different things. The editor's toolbar has
        // an underline button, so a document that carries one must arrive with it.
        const {value} = await mammoth.convertToHtml(
            {arrayBuffer: await file.arrayBuffer()},
            {styleMap: ['u => u']},
        )
        return value
    }

    const text = await file.text()
    if (extension === 'html' || extension === 'htm') return text
    // The only other editable type is `txt`, whose only structure is the paragraph break.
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
