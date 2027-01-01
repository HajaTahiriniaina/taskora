const MB = 1024 * 1024;
/** Plus gros fichier gardé hors ligne. */
export const MAX_FILE = 25 * MB;
/** Plus grosse image téléchargée d'elle-même. */
export const MAX_IMAGE = 5 * MB;
/** Place totale, miniatures comprises. */
export const MAX_TOTAL = 500 * MB;

/** Aucune application du téléphone ne sait ouvrir ce fichier. */
export class FileOpenError extends Error {}

/**
 * Fichiers du téléphone, dans le stockage privé de l'application. Les chemins sont relatifs à son
 * dossier, sans « .. » ; un fichier en cours d'écriture porte un autre nom que le fichier fini.
 */
export abstract class FileStore {
  /** Faux là où rien ne peut être gardé (mode essai navigateur). */
  abstract readonly available: boolean;
  /** Ajoute à la fin du fichier, créé au besoin. */
  abstract append(path: string, bytes: Uint8Array): Promise<void>;
  /** Efface tous les fichiers, finis ou non. */
  abstract clear(): Promise<void>;
  abstract list(): Promise<{ path: string; size: number }[]>;
  /** Ouvre le fichier dans une autre application ; `FileOpenError` si aucune ne convient. */
  abstract open(path: string, mime: string): Promise<void>;
  /** Sans erreur si le fichier n'existe pas. */
  abstract remove(path: string): Promise<void>;
  abstract rename(from: string, to: string): Promise<void>;
  /** Adresse d'affichage dans la page. */
  abstract url(path: string): Promise<string>;
}
