// API Node utilisées par les suites @board T2 et T3 (@types/node n'est pas une dépendance du
// projet) : Buffer pour les fichiers envoyés, fs et path pour l'état de SC-BOARD-023 et de
// SC-CARD-051 entre configurations.
declare const Buffer: { from(data: string, encoding: 'base64'): never };

declare module 'node:fs' {
  export function chmodSync(path: string, mode: number): void;
  export function existsSync(path: string): boolean;
  export function mkdirSync(path: string, options: { recursive: boolean }): void;
  export function readFileSync(path: string, encoding: 'utf8'): string;
  export function writeFileSync(path: string, data: string, options: { mode: number }): void;
}

declare module 'node:path' {
  export function dirname(path: string): string;
  export function join(...paths: string[]): string;
  export function resolve(...paths: string[]): string;
}
