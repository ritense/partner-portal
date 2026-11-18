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
 * FormIO's own messages in Dutch. Field labels come from the Valtimo form itself; these are the
 * renderer's validation and file-field texts, keyed as in `@formio/js`'s `en` translation (the
 * file-field strings are keyed by their English text, as the Bootstrap templates look them up).
 */
export const formioNl: Record<string, string> = {
    error: 'Controleer de onderstaande velden.',
    submitError: 'Controleer het formulier en herstel de fouten.',
    required: '{{field}} is verplicht',
    invalidOption: '{{field}} heeft een ongeldige waarde.',
    pattern: '{{field}} voldoet niet aan het patroon {{pattern}}',
    minLength: '{{field}} moet minstens {{length}} tekens bevatten.',
    maxLength: '{{field}} mag hoogstens {{length}} tekens bevatten.',
    min: '{{field}} mag niet kleiner zijn dan {{min}}.',
    max: '{{field}} mag niet groter zijn dan {{max}}.',
    invalid_email: '{{field}} moet een geldig e-mailadres zijn.',
    invalid_url: '{{field}} moet een geldige url zijn.',
    invalid_date: '{{field}} is geen geldige datum.',
    select: '{{field}} bevat een ongeldige keuze',
    fileTooSmall: 'Het bestand is te klein; het moet minstens {{ size }} zijn',
    fileTooBig: 'Het bestand is te groot; het mag hoogstens {{ size }} zijn',
    wrongFileType: 'Dit bestandstype is niet toegestaan; toegestaan is {{ pattern }}',
    noFilesSelected: 'Geen bestanden gekozen',
    uploading: 'Bezig met uploaden',
    remove: 'Verwijderen',
    yes: 'Ja',
    no: 'Nee',
    'Drop files to attach,': 'Sleep bestanden hierheen of',
    browseFiles: 'kies een bestand',
    succefullyUploaded: 'Geüpload',
    waitFileProcessing: 'Bezig met verwerken…',
    requestAborted: 'Upload afgebroken',
    fileWithDuplicatedNameLoaded: 'Er is al een bestand met deze naam',
    fileWithDuplicatedNameInProgress: 'Er is al een bestand met deze naam',
    removeBtnPressToRemove: 'Verwijder',
    file: 'bestand',
    pressToOpen: 'Open',
    completeStatus: 'voltooid',
    browseToAttachFileFor: 'Kies een bestand voor',
    allowedFileTypes: 'Toegestane bestandstypen',
    'File Name': 'Bestandsnaam',
    Size: 'Grootte',
}
