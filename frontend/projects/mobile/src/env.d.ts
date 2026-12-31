// Constantes fixées à la construction par l'option `define` de la cible `build` (angular.json),
// surchargeables avec `--define`.

/** Adresse du serveur Taskora, sans barre finale. Vide en production : à fournir à la construction. */
declare const TASKORA_SERVER_URL: string;

/** HTTP en clair admis (build de développement seulement). */
declare const TASKORA_ALLOW_CLEARTEXT: boolean;
