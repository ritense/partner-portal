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

/** Read at submit, not at open: somebody else may type between the two. */
export interface EditorContent {
    html: () => string
    text: () => string
}

const DOCX_MEDIA_TYPE =
    'application/vnd.openxmlformats-officedocument.wordprocessingml.document'

/**
 * The live editor, turned into the bytes a committed version is made of — in the browser, the
 * mirror of {@link documentToHtml} and for the same reason: the server never parses document
 * content. A version keeps its document's own type, so this branches on the same extension the
 * import did.
 */
export async function documentFromEditor(
    content: EditorContent,
    fileName: string,
): Promise<Blob> {
    const extension = fileName.split('.').pop()?.toLowerCase() ?? ''

    if (extension === 'docx') {
        // Imported on demand: the writer drags jszip, xmlbuilder2, htmlparser2 and axios behind
        // it, and committing a version is rare next to opening a page.
        const {default: htmlToDocx} = await import('@turbodocx/html-to-docx')
        const docx = await htmlToDocx(content.html(), null, {})
        return new Blob([docx as BlobPart], {type: DOCX_MEDIA_TYPE})
    }

    // Plain text cannot carry the editor's marks; the file's type is what we are preserving.
    if (extension === 'txt') return new Blob([content.text()], {type: 'text/plain'})

    if (extension === 'html' || extension === 'htm') {
        return new Blob([content.html()], {type: 'text/html'})
    }

    // No editable type reaches here, and guessing a format would re-create the bug this module
    // exists to fix: a version that is not the type of the document it was taken from.
    throw new Error(`A ${extension || 'nameless'} document cannot be written back`)
}
