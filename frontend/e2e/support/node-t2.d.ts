// API Node utilisées par les suites e2e (@types/node n'est pas une dépendance du projet) : Buffer
// pour les fichiers envoyés, fs pour relire un fichier téléchargé.
declare const Buffer: { from(data: string, encoding: 'base64'): never };

declare module 'node:fs' {
  export function readFileSync(path: string, encoding: 'utf8'): string;
}
