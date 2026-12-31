// @ts-check
const eslint = require('@eslint/js');
const { defineConfig, globalIgnores } = require('eslint/config');
const tseslint = require('typescript-eslint');
const angular = require('angular-eslint');
const perfectionist = require('eslint-plugin-perfectionist');

// Tri perfectionist : natural, asc (docs/architecture/frontend.md §5.2).
const sortOptions = { order: 'asc', type: 'natural' };

// Frontières (docs/specs/application-mobile.md, SC-MOB-013) : le web n'embarque rien du mobile, et la
// bibliothèque partagée ne dépend ni de l'un ni de l'autre.
const mobileOnly = {
  group: ['@aparajita/**', '@capacitor/**', '@capacitor-community/**', '@ionic/**', '**/mobile/**'],
  message: 'Réservé à projects/mobile.',
};
const outsideCore = {
  group: ['../**', '**/src/app/**'],
  message: 'projects/core ne dépend ni du web ni du mobile.',
};

module.exports = defineConfig([
  globalIgnores([
    'dist/',
    '.angular/',
    'node_modules/',
    'reports/',
    'public/',
    'projects/mobile/android/',
  ]),
  {
    files: ['**/*.ts'],
    extends: [
      eslint.configs.recommended,
      tseslint.configs.recommended,
      angular.configs.tsRecommended,
    ],
    plugins: { perfectionist },
    processor: angular.processInlineTemplates,
    rules: {
      '@angular-eslint/directive-selector': [
        'error',
        {
          type: 'attribute',
          prefix: 'tk',
          style: 'camelCase',
        },
      ],
      '@angular-eslint/component-selector': [
        'error',
        {
          type: 'element',
          prefix: 'tk',
          style: 'kebab-case',
        },
      ],
      // Correction automatique sans risque : en erreur.
      'perfectionist/sort-imports': ['error', sortOptions],
      'perfectionist/sort-named-imports': ['error', sortOptions],
      'perfectionist/sort-named-exports': ['error', sortOptions],
      'perfectionist/sort-union-types': ['error', sortOptions],
      'perfectionist/sort-intersection-types': ['error', sortOptions],
      // Types seulement, corrigés au lot B1 (recette §4.7) : en erreur.
      'perfectionist/sort-interfaces': ['error', sortOptions],
      'perfectionist/sort-object-types': ['error', sortOptions],
      // Réordonnancement à risque (ordre des inject(), des routes…) : avertissement en phase 2,
      // jamais corrigé automatiquement sur le code existant (lot B4).
      'perfectionist/sort-classes': ['warn', sortOptions],
      'perfectionist/sort-objects': ['warn', sortOptions],
      // Lot B2 (recette §4.7) : corrigés, en erreur. ignoreRestSiblings : la déstructuration
      // { a, ...reste } sert à omettre des propriétés (board.component.ts, onCardChanged).
      '@typescript-eslint/no-explicit-any': 'error',
      '@typescript-eslint/no-unused-vars': ['error', { ignoreRestSiblings: true }],
      'no-irregular-whitespace': 'error',
    },
  },
  {
    files: ['src/**/*.ts'],
    rules: { 'no-restricted-imports': ['error', { patterns: [mobileOnly] }] },
  },
  {
    files: ['projects/core/**/*.ts'],
    rules: { 'no-restricted-imports': ['error', { patterns: [mobileOnly, outsideCore] }] },
  },
  {
    files: ['**/*.html'],
    extends: [angular.configs.templateRecommended, angular.configs.templateAccessibility],
    rules: {
      // ligne de base phase 2 : erreurs d'accessibilité existantes, à corriger dans un chantier dédié.
      '@angular-eslint/template/click-events-have-key-events': 'warn', // ligne de base phase 2
      '@angular-eslint/template/interactive-supports-focus': 'warn', // ligne de base phase 2
      '@angular-eslint/template/label-has-associated-control': 'warn', // ligne de base phase 2
      // ligne de base phase 2 : le --fix supprimerait autofocus (changement de comportement).
      '@angular-eslint/template/no-autofocus': 'warn',
    },
  },
]);
