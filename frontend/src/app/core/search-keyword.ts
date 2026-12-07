const MAX_CODE_POINTS = 100;

/** Caractères retirés par le `trim` de PHP (même liste que `PhpString.trim` de board-service). */
const PHP_BLANKS = new Set([' ', '\t', '\n', '\r', '\0', '\x0B']);

/**
 * Valeur du paramètre `q` à envoyer : le serveur en tire le même mot-clé que s'il recevait la saisie
 * `q.trim()` entière, soit `mb_substr(trim(…), 0, 100)`, compté en points de code
 * (`BoardController::filters` côté Symfony ; `CardFilter.parse`, via `PhpString.trim` et
 * `PhpString.truncate`, côté board-service).
 *
 * La valeur fait au plus 101 points de code. Le serveur retrime avant de couper : si le 100e est un
 * blanc, les 100 premiers seuls le perdraient en queue. On leur ajoute alors le premier non-blanc qui
 * suit, qui retient ce blanc et que la coupe à 100 écarte ensuite. Les blancs intermédiaires sont
 * omis : le serveur ne les garde pas.
 */
export function serverKeyword(q: string): string {
  const trimmed = phpTrim(q.trim());
  const codePoints = Array.from(trimmed);
  if (codePoints.length <= MAX_CODE_POINTS) return trimmed;
  // La chaîne est trimée : un non-blanc existe toujours à partir du 100e rang.
  let k = MAX_CODE_POINTS - 1;
  while (PHP_BLANKS.has(codePoints[k])) k++;
  const head = codePoints.slice(0, MAX_CODE_POINTS).join('');
  return k === MAX_CODE_POINTS - 1 ? head : head + codePoints[k];
}

/**
 * Mot-clé à envoyer à la recherche des archives. Il part de la même saisie que le filtre du tableau :
 * `.trim()` JS, trim PHP, puis coupe aux 100 premiers points de code (comme `mb_substr` ; jamais au
 * milieu d'une paire de substitution). Il est ensuite retrimé (trim PHP), parce que les deux serveurs
 * se contentent de trimer le `q` des archives sans le couper (`BoardController.php:187` côté Symfony,
 * `ArchiveSearch.java` côté board-service) : le front aligne donc lui-même cette recherche sur la
 * limite de 100 points de code du reste de l'application.
 *
 * Écart inévitable avec le tableau : son serveur ne retrime pas après la coupe
 * (`BoardController.php:123` côté Symfony, `CardFilter.java` côté board-service). Si la coupe laisse
 * un blanc en queue, le tableau le garde, les archives non. Ex. `'a'×99 + ' b…'` : le tableau cherche
 * `'a'×99 + ' '`, les archives `'a'×99` (leur serveur trimerait de toute façon ce blanc final).
 *
 * Ne pas envoyer `serverKeyword` aux archives : son éventuel 101e point de code, écarté par la coupe
 * du filtre du tableau, serait gardé par les archives.
 */
export function effectiveKeyword(q: string): string {
  const head = Array.from(phpTrim(q.trim())).slice(0, MAX_CODE_POINTS).join('');
  return phpTrim(head);
}

function phpTrim(value: string): string {
  let start = 0;
  let end = value.length;
  while (start < end && PHP_BLANKS.has(value[start])) start++;
  while (end > start && PHP_BLANKS.has(value[end - 1])) end--;
  return value.slice(start, end);
}
