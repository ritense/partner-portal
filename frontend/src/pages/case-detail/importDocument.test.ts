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
import {documentToHtml} from './importDocument'
import {documentFromEditor} from './exportDocument'

describe('documentToHtml', () => {
    // The only way to author a real `.docx` here is the writer this change adds; a hand-rolled
    // ZIP would prove nothing about what Word and mammoth agree on.
    it('reads a Word document as HTML, underline and all', async () => {
        const docx = await documentFromEditor(
            {
                html: () => '<h1>Risicoprofiel</h1><p><strong>vet</strong> <u>onderstreept</u></p>',
                text: () => '',
            },
            'Risicoprofiel.docx',
        )

        const html = await documentToHtml(docx, 'Risicoprofiel.docx')

        expect(html).toContain('<h1>Risicoprofiel</h1>')
        expect(html).toContain('<strong>vet</strong>')
        expect(html).toContain('<u>onderstreept</u>')
    })

    it('passes an HTML document through verbatim', async () => {
        const source = '<h1>Toelichting</h1><p>Een <em>cursieve</em> zin.</p>'

        expect(await documentToHtml(new Blob([source]), 'Toelichting.html')).toBe(source)
        expect(await documentToHtml(new Blob([source]), 'Toelichting.htm')).toBe(source)
    })

    it('splits a text document into paragraphs on blank lines', async () => {
        const source = 'Eerste alinea\n\nTweede alinea\r\n\r\nDerde alinea'

        expect(await documentToHtml(new Blob([source]), 'Notitie.txt')).toBe(
            '<p>Eerste alinea</p><p>Tweede alinea</p><p>Derde alinea</p>',
        )
    })

    it('escapes markup in a text document rather than letting it through as HTML', async () => {
        const source = '<script>alert("x")</script> & co'

        expect(await documentToHtml(new Blob([source]), 'Notitie.txt')).toBe(
            '<p>&lt;script&gt;alert("x")&lt;/script&gt; &amp; co</p>',
        )
    })
})
