// SC-MOB-015 : crochet `capacitor:copy:before`, joué par la CLI Capacitor avant de copier l'application web
// dans le projet Android. Refuse un dossier construit pour le mode essai navigateur.
// Usage direct : node verifier-webdir.mjs <dossier>. Sortie : 0 conforme, 1 refusé, 2 contrôle impossible.
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

const MARK = 'taskora-remplacant-navigateur';

const directory = process.argv[2] ?? process.env.CAPACITOR_WEB_DIR;
try {
  if (!directory) throw new Error('dossier non indiqué');
  const files = readdirSync(directory, { recursive: true })
    .map((name) => join(directory, name))
    .filter((path) => statSync(path).isFile());
  if (!files.some((path) => path.endsWith('.js')))
    throw new Error(`aucun script dans ${directory}`);
  const found = files.filter((path) => readFileSync(path).includes(MARK));
  if (found.length > 0) {
    console.error(`ROUGE : mode essai navigateur, jamais dans un APK : ${found.join(', ')}`);
    process.exit(1);
  }
} catch (error) {
  console.error(`ROUGE : contrôle impossible : ${error.message}`);
  process.exit(2);
}
