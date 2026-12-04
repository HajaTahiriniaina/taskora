const MAX_CODE_POINTS = 100;

/** Caractères retirés par le `trim` de PHP (même liste que `PhpString.trim` de board-service). */
const PHP_BLANKS = new Set([' ', '\t', '\n', '\r', '\0', '\x0B']);

/**
 * Valeur du paramètre `q` à envoyer : équivalent de `mb_substr(trim(q), 0, 100)` appliqué par le
 * serveur (BoardController.php:123, CardFilter.java:128), compté en points de code.
 *
 * Le serveur retrime avant de couper : si le 100e caractère est un blanc, on prolonge jusqu'au
 * premier non-blanc, faute de quoi ce blanc se retrouverait en queue et serait perdu.
 */
export function serverKeyword(q: string): string {
  const trimmed = phpTrim(q.trim());
  const codePoints = Array.from(trimmed);
  if (codePoints.length <= MAX_CODE_POINTS) return trimmed;
  let last = MAX_CODE_POINTS - 1;
  while (PHP_BLANKS.has(codePoints[last])) last++;
  return codePoints.slice(0, last + 1).join('');
}

function phpTrim(value: string): string {
  let start = 0;
  let end = value.length;
  while (start < end && PHP_BLANKS.has(value[start])) start++;
  while (end > start && PHP_BLANKS.has(value[end - 1])) end--;
  return value.slice(start, end);
}
