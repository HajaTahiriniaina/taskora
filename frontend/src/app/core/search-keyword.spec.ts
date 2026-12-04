import { serverKeyword } from './search-keyword';

// Référence du comportement serveur, écrite indépendamment du code de production :
// Symfony `mb_substr(trim($q), 0, 100)`, board-service `PhpString.truncate(PhpString.trim(q), 100)`.
const PHP_TRIM = new Set([' ', '\t', '\n', '\r', '\x00', '\x0B']);
const MAX = 100;

function phpTrim(value: string): string {
  let start = 0;
  let end = value.length;
  while (start < end && PHP_TRIM.has(value[start])) start++;
  while (end > start && PHP_TRIM.has(value[end - 1])) end--;
  return value.slice(start, end);
}

/** S(x) : ce que le serveur utilise réellement comme mot-clé quand il reçoit `x`. */
function serverSide(value: string): string {
  return Array.from(phpTrim(value)).slice(0, MAX).join('');
}

/** Valeur exacte attendue : t = trim PHP du trim JS, coupé au premier non-blanc à l'indice ≥ 99. */
function expectedSent(value: string): string {
  const t = phpTrim(value.trim());
  const cp = Array.from(t);
  if (cp.length <= MAX) return t;
  let k = MAX - 1;
  while (PHP_TRIM.has(cp[k])) k++;
  return cp.slice(0, k + 1).join('');
}

const codePoints = (value: string) => Array.from(value).length;
const LONE_SURROGATE = /\p{Surrogate}/u;

/** Générateur pseudo-aléatoire à graine fixe (mulberry32) : jeu d'entrées reproductible. */
function seeded(seed: number): () => number {
  let state = seed;
  return () => {
    state = (state + 0x6d2b79f5) | 0;
    let r = Math.imul(state ^ (state >>> 15), 1 | state);
    r = (r + Math.imul(r ^ (r >>> 7), 61 | r)) ^ r;
    return ((r ^ (r >>> 14)) >>> 0) / 4294967296;
  };
}

function generatedInputs(count: number): string[] {
  const random = seeded(20261204);
  const letters = ['a', 'b', '#', '%', '_', 'é', 'é', '漢', '😀', '👍', ' ', '　'];
  const blanks = [' ', '\t', '\n', '\r', '\x00', '\x0B', '\f'];
  const pick = (list: string[]) => list[Math.floor(random() * list.length)];
  return Array.from({ length: count }, () => {
    const length = Math.floor(random() * 260);
    let out = '';
    while (codePoints(out) < length) {
      // De temps en temps une longue course de blancs, pour tomber sur la frontière des 100.
      out +=
        random() < 0.04
          ? Array.from({ length: Math.floor(random() * 40) }, () => pick(blanks)).join('')
          : random() < 0.15
            ? pick(blanks)
            : pick(letters);
    }
    return out;
  });
}

const HANDWRITTEN: string[] = [
  '',
  ' ',
  '\x00',
  ' \x00 a \x00 ',
  'paiement',
  '  #12  ',
  'a'.repeat(99),
  'a'.repeat(100),
  'a'.repeat(101),
  'a'.repeat(8000),
  'é'.repeat(1300),
  '😀'.repeat(100),
  '😀'.repeat(101),
  '😀'.repeat(1000),
  'a'.repeat(99) + '😀' + 'b'.repeat(50),
  'a'.repeat(100) + '😀',
  ' '.repeat(5) + 'a'.repeat(150),
  '\x00'.repeat(3) + 'a'.repeat(150),
  '\x00  \x00' + 'a'.repeat(150) + '\x00  ',
  'a'.repeat(99) + ' b' + 'c'.repeat(50),
  'a'.repeat(99) + ' \t\x00\x0B\r\nb' + 'c'.repeat(50),
  'a'.repeat(98) + '  b' + 'c'.repeat(50),
  'a'.repeat(99) + ' '.repeat(500) + '😀' + 'c'.repeat(500),
  'a'.repeat(99) + ' '.repeat(500),
  'a'.repeat(99) + ' ' + 'b'.repeat(50),
  'a'.repeat(99) + '\f' + 'b'.repeat(50),
  ' 　' + 'a'.repeat(150) + ' ',
  '\x00 ' + 'a'.repeat(150),
];

describe('serverKeyword (mot-clé envoyé au serveur)', () => {
  it('SC-CARD-023 — mot-clé court : inchangé, hormis les blancs en tête et en queue', () => {
    expect(serverKeyword('paiement')).toBe('paiement');
    expect(serverKeyword('  Paiement CB  ')).toBe('Paiement CB');
    expect(serverKeyword('\t#12\n')).toBe('#12');
    expect(serverKeyword('100 % _ réglé 😀')).toBe('100 % _ réglé 😀');
  });

  it('SC-CARD-023 — entrée vide, blancs seuls ou NUL seul : chaîne vide', () => {
    for (const input of ['', '   ', ' \t\n\r\x0B ', '\x00', ' \x00\x00 ', '\x00 \t \x00']) {
      expect(serverKeyword(input), JSON.stringify(input)).toBe('');
    }
  });

  it('SC-CARD-023 — NUL en tête et en queue retirés, comme le trim du serveur', () => {
    expect(serverKeyword('\x00paiement\x00')).toBe('paiement');
    expect(serverKeyword(' \x00 paiement \x00 ')).toBe('paiement');
    expect(serverKeyword('pai\x00ement')).toBe('pai\x00ement');
  });

  it('SC-CARD-023 — exactement 100 caractères : envoyé en entier', () => {
    const exact = 'a'.repeat(99) + 'z';

    expect(serverKeyword(exact)).toBe(exact);
  });

  it('SC-CARD-023 — 101 puis 8000 caractères : seuls les 100 premiers sont envoyés', () => {
    expect(serverKeyword('a'.repeat(100) + 'z')).toBe('a'.repeat(100));
    expect(serverKeyword('b'.repeat(100) + 'z'.repeat(7900))).toBe('b'.repeat(100));
  });

  it.each([650, 1000])(
    'SC-CARD-023 — %i emojis : 100 emojis (points de code), aucune paire de substitution coupée',
    (count) => {
      const sent = serverKeyword('😀'.repeat(count));

      expect(sent).toBe('😀'.repeat(100));
      expect(sent.length).toBe(200);
      expect(codePoints(sent)).toBe(100);
      expect(LONE_SURROGATE.test(sent)).toBe(false);
    },
  );

  it('SC-CARD-023 — accents et emojis à cheval sur la frontière des 100', () => {
    // 99 « é » puis un emoji : l'emoji est le 100e point de code, il reste entier.
    const astride = serverKeyword('é'.repeat(99) + '😀' + 'à'.repeat(50));
    expect(astride).toBe('é'.repeat(99) + '😀');
    expect(astride.length).toBe(101);
    expect(LONE_SURROGATE.test(astride)).toBe(false);

    // Alternance : 50 paires « é😀 » font 100 points de code et 150 unités UTF-16.
    const mixed = serverKeyword('é😀'.repeat(80));
    expect(mixed).toBe('é😀'.repeat(50));
    expect(mixed.length).toBe(150);
  });

  it('SC-CARD-023 — blancs de tête et de queue retirés AVANT la coupe', () => {
    expect(serverKeyword(' '.repeat(5) + 'a'.repeat(150))).toBe('a'.repeat(100));
    expect(serverKeyword('\n\t' + 'a'.repeat(100) + ' '.repeat(8000))).toBe('a'.repeat(100));
    expect(serverKeyword('\x00'.repeat(5) + 'a'.repeat(150))).toBe('a'.repeat(100));
    expect(serverKeyword('\x00  \x00' + 'a'.repeat(150) + '\x00 ')).toBe('a'.repeat(100));
  });

  it('SC-CARD-023 — 100e caractère espace : envoyé jusqu’au caractère suivant, le serveur garde l’espace', () => {
    const input = 'a'.repeat(99) + ' b' + 'c'.repeat(50);

    const sent = serverKeyword(input);

    expect(sent).toBe('a'.repeat(99) + ' b');
    expect(codePoints(sent)).toBe(101);
    expect(serverSide(sent)).toBe('a'.repeat(99) + ' ');
  });

  it('SC-CARD-023 — course de blancs (tabulation, NUL, saut de ligne) sur la frontière : conservée jusqu’au premier non-blanc', () => {
    const run = ' \t\x00\x0B\r\n';
    const sent = serverKeyword('a'.repeat(99) + run + '😀' + 'c'.repeat(50));

    expect(sent).toBe('a'.repeat(99) + run + '😀');
    expect(codePoints(sent)).toBe(99 + run.length + 1);
    expect(serverSide(sent)).toBe('a'.repeat(99) + ' ');
  });

  it('SC-CARD-023 — blanc juste avant la frontière : coupe à 100 sans extension', () => {
    expect(serverKeyword('a'.repeat(98) + ' b' + 'c'.repeat(50))).toBe('a'.repeat(98) + ' b');
  });

  it('SC-CARD-023 — espace insécable ou saut de page au 100e rang : pas un blanc pour le serveur, coupe à 100', () => {
    for (const blank of [' ', '\f']) {
      const sent = serverKeyword('a'.repeat(99) + blank + 'b'.repeat(50));

      expect(sent, JSON.stringify(blank)).toBe('a'.repeat(99) + blank);
    }
  });

  it('SC-CARD-023 — propriété : le serveur obtient le même mot-clé qu’avec la saisie entière', () => {
    for (const input of [...HANDWRITTEN, ...generatedInputs(600)]) {
      const sent = serverKeyword(input);

      expect(serverSide(sent), JSON.stringify(input)).toBe(serverSide(input.trim()));
    }
  });

  it('SC-CARD-023 — propriété : jamais plus de 100 points de code, sauf course de blancs (borne exacte k+1)', () => {
    let extended = 0;
    for (const input of [...HANDWRITTEN, ...generatedInputs(600)]) {
      const sent = serverKeyword(input);
      const expected = expectedSent(input);

      expect(sent, JSON.stringify(input)).toBe(expected);
      expect(LONE_SURROGATE.test(sent), JSON.stringify(input)).toBe(false);
      if (codePoints(sent) > MAX) {
        extended++;
        // Au-delà de 100 : seulement des blancs depuis le 100e rang, puis un seul non-blanc.
        const tail = Array.from(sent).slice(MAX - 1);
        expect(PHP_TRIM.has(tail[tail.length - 1])).toBe(false);
        expect(tail.slice(0, -1).every((c) => PHP_TRIM.has(c))).toBe(true);
      }
    }
    // Garde-fou du jeu d'entrées : le cas étendu est bien exercé.
    expect(extended).toBeGreaterThan(5);
  });
});
