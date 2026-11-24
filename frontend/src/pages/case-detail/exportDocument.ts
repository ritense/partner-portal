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
 * The writer's last act is to decide what to hand back, and it asks the question in Node's
 * dialect: `hasOwnProperty.call(global, 'Buffer')`, then the same for `Blob`. `global` is Node's
 * name for the global object and does not exist in a browser, so the check throws
 * `ReferenceError` before it can reach the `Blob` branch that was written for us — the whole
 * conversion fails on a line meant to decide its return type. Its `browser` build does this too.
 *
 * Teaching it the name it looks for is enough: `globalThis` has no `Buffer`, so it takes the
 * `Blob` branch. Set here rather than with Vite's `define`, which rewrites the identifier in
 * every module and would tell any dependency doing `typeof global` that it is running on a
 * server.
 */
function nameTheGlobalObject(): void {
    const scope = globalThis as typeof globalThis & {global?: typeof globalThis}
    scope.global ??= globalThis
}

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
        nameTheGlobalObject()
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
