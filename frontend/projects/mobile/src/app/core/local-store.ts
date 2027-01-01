/** Résultat des contrôles de chiffrement ; `null` : non prouvé. */
export interface EncryptionProof {
  /** Le fichier de base commence par l'en-tête SQLite en clair. */
  headerIsPlain: boolean | null;
  /** La base refuse de s'ouvrir sans la clé. */
  opensOnlyWithKey: boolean | null;
}

/** Base locale chiffrée de l'application. */
export abstract class LocalStore {
  /** Efface la base et sa clé. */
  abstract destroy(): Promise<void>;
  /** `null` : cette plateforme n'a pas de chiffrement à contrôler. */
  abstract encryptionProof(): Promise<EncryptionProof | null>;
  abstract read(key: string): Promise<null | string>;
  abstract write(key: string, value: string): Promise<void>;
}
