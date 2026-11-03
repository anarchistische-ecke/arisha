import js from '@eslint/js'
import globals from 'globals'
import reactHooks from 'eslint-plugin-react-hooks'
import reactRefresh from 'eslint-plugin-react-refresh'
import tseslint from 'typescript-eslint'

export default [
  { ignores: ['dist', 'src/api/generated.ts', 'test-results', 'playwright-report'] },
  { files: ['playwright.config.ts', 'e2e/**/*.ts'], languageOptions: { globals: globals.node } },
  js.configs.recommended,
  { files: ['public/status/*.js', 'src/**/*.test.js'], languageOptions: { globals: globals.browser } },
  ...tseslint.configs.recommended,
  reactHooks.configs.flat.recommended,
  reactRefresh.configs.vite,
  {
    files: ['**/*.{ts,tsx}'],
    languageOptions: {
      ecmaVersion: 2022,
      globals: globals.browser,
      parserOptions: { ecmaVersion: 'latest', sourceType: 'module' },
    },
  },
]

