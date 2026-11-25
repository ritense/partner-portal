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
 * renderer's validation and file-field texts, keyed as in formiojs's `en` translation (the
 * file-field strings are keyed by their English text, as the Bootstrap templates look them up).
 */
export const formioNl: Record<string, string> = {
    error: 'Controleer de onderstaande velden.',
    submitError: 'Controleer het formulier en herstel de fouten.',
    required: '{{field}} is verplicht',
    pattern: '{{field}} voldoet niet aan het patroon {{pattern}}',
    minLength: '{{field}} moet minstens {{length}} tekens bevatten.',
    maxLength: '{{field}} mag hoogstens {{length}} tekens bevatten.',
    min: '{{field}} mag niet kleiner zijn dan {{min}}.',
    max: '{{field}} mag niet groter zijn dan {{max}}.',
    invalid_email: '{{field}} moet een geldig e-mailadres zijn.',
    invalid_url: '{{field}} moet een geldige url zijn.',
    invalid_date: '{{field}} is geen geldige datum.',
    select: '{{field}} bevat een ongeldige keuze',
    'File is too small; it must be at least {{ size }}':
        'Het bestand is te klein; het moet minstens {{ size }} zijn',
    'File is too big; it must be at most {{ size }}':
        'Het bestand is te groot; het mag hoogstens {{ size }} zijn',
    'File is the wrong type; it must be {{ pattern }}':
        'Dit bestandstype is niet toegestaan; toegestaan is {{ pattern }}',
    'File with the same name is already uploaded': 'Er is al een bestand met deze naam',
    'File with the same name is already being uploaded': 'Er is al een bestand met deze naam',
    'Starting upload...': 'Bezig met uploaden',
    'Processing file. Please wait...': 'Bezig met verwerken…',
    'File processing has been failed.': 'Het verwerken van het bestand is mislukt.',
    'Drop files to attach,': 'Sleep bestanden hierheen',
    or: 'of',
    browse: 'kies een bestand',
    Complete: 'voltooid',
    'Remove button. Press to remove ': 'Verwijder ',
    'Press to open ': 'Open ',
    'Browse to attach file for ': 'Kies een bestand voor ',
    'Allowed file types: ': 'Toegestane bestandstypen: ',
    'File Name': 'Bestandsnaam',
    Size: 'Grootte',
    Type: 'Type',
}
