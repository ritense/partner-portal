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
import * as Y from 'yjs'

/**
 * The smallest edit that produces what was typed: the unchanged head and tail are left alone, so
 * a remote edit elsewhere in the same paragraph survives rather than being replaced by this
 * browser's whole copy of the text. This is what a `<textarea>` costs that a ProseMirror binding
 * gives for free — the DOM hands over a whole string, and a whole string written back would
 * delete and reinsert every character.
 */
export function mergeInto(text: Y.Text, next: string) {
    const previous = text.toString()
    if (previous === next) return

    let head = 0
    while (head < previous.length && head < next.length && previous[head] === next[head]) head += 1

    let tail = 0
    while (
        tail < previous.length - head &&
        tail < next.length - head &&
        previous[previous.length - 1 - tail] === next[next.length - 1 - tail]
    ) {
        tail += 1
    }

    text.doc?.transact(() => {
        const removed = previous.length - head - tail
        if (removed > 0) text.delete(head, removed)
        const inserted = next.slice(head, next.length - tail)
        if (inserted) text.insert(head, inserted)
    })
}
