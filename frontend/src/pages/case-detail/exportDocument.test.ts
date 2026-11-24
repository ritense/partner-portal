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
import {describe, expect, it} from 'vitest'
import {documentFromEditor, type EditorContent} from './exportDocument'
import {documentToHtml} from './importDocument'

/**
 * Everything the editor can express: StarterKit plus underline and link. A `.docx` that carries
 * all of it carries anything a user can type.
 */
const FIXTURE =
    '<h1>Risicoprofiel medicijn X</h1>' +
    '<h2>Bevindingen</h2>' +
    '<h3>Toelichting</h3>' +
    '<p><strong>vet</strong> <em>cursief</em> <u>onderstreept</u> <s>doorgehaald</s></p>' +
    '<ul><li><p>eerste</p><ul><li><p>genest</p></li></ul></li><li><p>tweede</p></li></ul>' +
    '<ol><li><p>een</p></li><li><p>twee</p></li></ol>' +
    '<blockquote><p>citaat</p></blockquote>' +
    '<hr>' +
    '<p><a href="https://example.org">verwijzing</a></p>'

const editor = (html: string, text = ''): EditorContent => ({
    html: () => html,
    text: () => text,
})

/**
 * The writer stores the archive's parts uncompressed, so the OOXML reads straight out of the
 * bytes — which keeps a zip library out of this test. windows-1252 maps every byte to a
 * character, so the markup survives the decode even where the ZIP framing is not text.
 */
async function archiveText(blob: Blob): Promise<string> {
    return new TextDecoder('windows-1252').decode(await blob.arrayBuffer())
}

describe('documentFromEditor', () => {
    /**
     * These tests run on Node, and the one place that difference is load-bearing is here: the
     * writer decides its return type with `hasOwnProperty.call(global, 'Buffer')`, and `global`
     * exists on Node and not in a browser. Without this case the suite passed while every commit
     * of a Word document failed in the portal with a bare `ReferenceError`.
     */
    it('writes a Word document in a browser, which has no `global`', async () => {
        // Node's own types declare `global` as always present, which is the assumption under
        // test, so the cast goes through `unknown` to make it optional enough to remove.
        const scope = globalThis as unknown as {global?: typeof globalThis}
        const node = scope.global
        delete scope.global

        try {
            const blob = await documentFromEditor(editor(FIXTURE), 'Risicoprofiel.docx')

            expect((await archiveText(blob)).slice(0, 2)).toBe('PK')
        } finally {
            scope.global = node
        }
    })

    it("writes a Word document that carries the editor's headings, marks and nested lists", async () => {
        const blob = await documentFromEditor(editor(FIXTURE), 'Risicoprofiel medicijn X.docx')

        const archive = await archiveText(blob)
        expect(archive.slice(0, 2)).toBe('PK')
        expect(archive).toContain('word/document.xml')
        expect(archive).toContain('Heading1')
        expect(archive).toContain('Heading2')
        expect(archive).toContain('Heading3')
        expect(archive).toContain('<w:u w:val="single"/>')
        expect(archive).toContain('w:ilvl w:val="0"')
        expect(archive).toContain('w:ilvl w:val="1"')

        // The snapshot view reads a committed version back with the importer, so the round trip
        // is the viewer's own path as much as it is Word's.
        const readBack = await documentToHtml(blob, 'Risicoprofiel medicijn X v1.docx')
        expect(readBack).toContain('<h1>Risicoprofiel medicijn X</h1>')
        expect(readBack).toContain('<h2>Bevindingen</h2>')
        expect(readBack).toContain('<h3>Toelichting</h3>')
        expect(readBack).toContain('<strong>vet</strong>')
        expect(readBack).toContain('<em>cursief</em>')
        expect(readBack).toContain('<u>onderstreept</u>')
        expect(readBack).toContain('<ul><li>eerste<ul><li>genest</li></ul></li><li>tweede</li></ul>')
        expect(readBack).toContain('<ol><li>een</li><li>twee</li></ol>')
        expect(readBack).toContain('<a href="https://example.org">verwijzing</a>')
    })

    it("writes a text document as the editor's plain text", async () => {
        const blob = await documentFromEditor(
            editor(FIXTURE, 'Risicoprofiel\n\nBevindingen'),
            'Notitie.txt',
        )

        expect(blob.type).toBe('text/plain')
        expect(await blob.text()).toBe('Risicoprofiel\n\nBevindingen')
    })

    it("writes an HTML document as the editor's HTML verbatim", async () => {
        const blob = await documentFromEditor(editor(FIXTURE), 'Toelichting.html')

        expect(blob.type).toBe('text/html')
        expect(await blob.text()).toBe(FIXTURE)
    })

    it('writes a .htm document as HTML too', async () => {
        const blob = await documentFromEditor(editor(FIXTURE), 'Toelichting.htm')

        expect(await blob.text()).toBe(FIXTURE)
    })

    it('refuses a type the portal cannot write', async () => {
        await expect(documentFromEditor(editor(FIXTURE), 'Aanvraag.odt')).rejects.toThrow()
    })
})
