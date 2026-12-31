// Lecture des fichiers du dépôt par les tests (les tests partent de frontend/).
interface FileSystem {
  readdirSync(path: string, options: { recursive: true }): string[];
  readFileSync(path: string, encoding: 'utf8'): string;
}

const { readdirSync, readFileSync } = (
  globalThis as unknown as { process: { getBuiltinModule(id: string): FileSystem } }
).process.getBuiltinModule('node:fs');

export const readRepoFile = (path: string): string => readFileSync(path, 'utf8');

/** Chemins complets des fichiers d'un dossier, sous-dossiers compris. */
export const listRepoFiles = (directory: string): string[] =>
  readdirSync(directory, { recursive: true }).map((path) => `${directory}/${path}`);
