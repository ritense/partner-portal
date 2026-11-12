import js from '@eslint/js'
import globals from 'globals'
import reactHooks from 'eslint-plugin-react-hooks'
import reactRefresh from 'eslint-plugin-react-refresh'
import header from 'eslint-plugin-header'
import tseslint from 'typescript-eslint'
import {defineConfig, globalIgnores} from 'eslint/config'

header.rules.header.meta.schema = false

export default defineConfig([
  globalIgnores(['dist', '*.config.ts', 'src/api/generated/**']),
  {
    files: ['**/*.{ts,tsx}'],
    extends: [
      js.configs.recommended,
      tseslint.configs.recommended,
      reactHooks.configs.flat.recommended,
      reactRefresh.configs.vite,
    ],
    plugins: {
      header,
    },
    languageOptions: {
      ecmaVersion: 2020,
      globals: globals.browser,
    },
    rules: {
      indent: ['error', 4, { SwitchCase: 1 }],
      'header/header': ['error', 'block', {
        pattern: [
          '',
          ` \\* Copyright \\d{4} Ritense BV, the Netherlands\\.`,
          ' \\*',
          ' \\* Licensed under EUPL, Version 1\\.2 \\(the "License"\\);',
          ' \\* you may not use this file except in compliance with the License\\.',
          ' \\* You may obtain a copy of the License at',
          ' \\*',
          ' \\* https://joinup\\.ec\\.europa\\.eu/collection/eupl/eupl-text-eupl-12',
          ' \\*',
          ' \\* Unless required by applicable law or agreed to in writing, software',
          ' \\* distributed under the License is distributed on an "AS IS" basis,',
          ' \\* WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied\\.',
          ' \\* See the License for the specific language governing permissions and',
          ' \\* limitations under the License\\.',
          ' ',
        ].join('\n'),
        template: [
          '',
          ` * Copyright ${new Date().getFullYear()} Ritense BV, the Netherlands.`,
          ' *',
          ' * Licensed under EUPL, Version 1.2 (the "License");',
          ' * you may not use this file except in compliance with the License.',
          ' * You may obtain a copy of the License at',
          ' *',
          ' * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12',
          ' *',
          ' * Unless required by applicable law or agreed to in writing, software',
          ' * distributed under the License is distributed on an "AS IS" basis,',
          ' * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.',
          ' * See the License for the specific language governing permissions and',
          ' * limitations under the License.',
          ' ',
        ].join('\n'),
      }],
    },
  },
])
