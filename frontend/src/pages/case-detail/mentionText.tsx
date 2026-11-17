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

/** One run of a comment body: either an organisation mention or the plain text around it. */
interface MentionSegment {
    text: string
    isMention: boolean
}

/**
 * A comment body with `@Organisatie` marked up. A mention is plain text somebody typed, styled
 * only when it names an organisation really on this case; there is no index, no hidden id and no
 * autocomplete.
 *
 * Purely visual: nothing is notified or mailed.
 */
export function MentionText({body, organisations}: {body: string; organisations: string[]}) {
    return (
        <>
            {splitMentions(body, organisations).map((segment, position) => (
                <span
                    key={position}
                    className={segment.isMention ? 'comment-panel__mention' : undefined}
                >
                    {segment.text}
                </span>
            ))}
        </>
    )
}

/**
 * Splits a body into mentions and the text around them. Two accommodations for names containing
 * spaces: candidates are tried longest first, so `@Farma BV` is not cut short at `@Farma`, and
 * every multi-word name also matches without its spaces, which is what people type.
 */
function splitMentions(body: string, organisations: string[]): MentionSegment[] {
    const candidates = mentionCandidates(organisations)
    if (candidates.length === 0) return body ? [{text: body, isMention: false}] : []

    const lower = body.toLowerCase()
    const segments: MentionSegment[] = []
    let plain = ''
    let index = 0

    const flush = () => {
        if (plain) segments.push({text: plain, isMention: false})
        plain = ''
    }

    while (index < body.length) {
        if (body[index] === '@') {
            const match = candidates.find((candidate) => lower.startsWith(candidate, index + 1))
            if (match) {
                flush()
                segments.push({text: body.slice(index, index + 1 + match.length), isMention: true})
                index += 1 + match.length
                continue
            }
        }
        plain += body[index]
        index += 1
    }

    flush()
    return segments
}

/** Lower-cased for matching, de-duplicated, and longest first so the greedy scan above is right. */
function mentionCandidates(organisations: string[]): string[] {
    const names = new Set<string>()
    organisations
        .map((organisation) => organisation.trim())
        .filter((organisation) => organisation.length > 0)
        .forEach((organisation) => {
            names.add(organisation.toLowerCase())
            names.add(organisation.replace(/\s+/g, '').toLowerCase())
        })
    return [...names].sort((a, b) => b.length - a.length)
}
