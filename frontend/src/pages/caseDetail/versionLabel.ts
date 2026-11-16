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

/**
 * `1` → `1.0`, the way a version is written everywhere it is shown.
 *
 * One integer per commit, with a minor part that is always zero. The prototype draws `2.1` and
 * `0.2`, implying a minor part that moves on save — but there is no save, and a number that
 * ticked on a background checkpoint would change under a reader while somebody else types. The
 * backend formats the Documenten tab's column the same way; this is the editor's copy of that
 * one rule, kept beside the other colocated display helpers.
 */
export function versionLabel(version: number): string {
    return `${version}.0`
}
