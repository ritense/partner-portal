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
import {useParams} from 'react-router-dom'

// Stub: this story only makes /dossiers/:id reachable. The data hook, identity header,
// loading/not-found states and back-link land in the next story.
export function CaseDetailPage() {
    const {id} = useParams<{id: string}>()
    return (
        <div className="case-detail-page">
            <p>Dossier {id}</p>
        </div>
    )
}
