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
import ReactMarkdown, {type Components} from 'react-markdown'

// Valtimo renders a Text widget's content as markdown; react-markdown never emits raw HTML and its
// default URL transform already drops script URLs.
const components: Components = {
    a: ({href, children}) =>
        href ? (
            <a href={href} target="_blank" rel="noopener noreferrer">
                {children}
            </a>
        ) : (
            <>{children}</>
        ),
}

export function TextWidget({content}: {content: string}) {
    return (
        <div className="text-widget">
            <ReactMarkdown components={components}>{content}</ReactMarkdown>
        </div>
    )
}
