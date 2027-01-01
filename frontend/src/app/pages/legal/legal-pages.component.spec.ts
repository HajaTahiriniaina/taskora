import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Type } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { authInterceptor } from '../../core/auth.interceptor';
import { AuthService } from '../../core/auth.service';
import { ToastService } from '../../core/toast.service';
import { LegalNoticeComponent } from './legal-notice.component';
import { PrivacyComponent } from './privacy.component';

// Lot 6 : mentions légales et confidentialité. Valeurs toutes fictives.

const INFO = {
  backupRetention: 'Sauvegardes : durée fictive',
  contactEmail: 'contact@exemple.invalid',
  dataCountry: 'Pays fictif',
  editorAddress: '1 rue Fictive\n00000 Villefictive',
  editorName: 'Éditeur Fictif',
  hostAddress: '2 rue Inventée',
  hostContact: 'hebergeur@exemple.invalid',
  hostName: 'Hébergeur Fictif',
  legalBasis: 'Base légale fictive',
  logRetention: 'Journaux : durée fictive',
  publicationDirector: 'Direction Fictive',
  requestDelay: 'Délai fictif',
  supervisoryAuthority: 'Autorité fictive',
};

type Key = keyof typeof INFO;
type Row = [section: string, label: string, key: Key];

const NOTICE_ROWS: Row[] = [
  ['Éditeur', 'Nom', 'editorName'],
  ['Éditeur', 'Adresse', 'editorAddress'],
  ['Éditeur', 'Contact', 'contactEmail'],
  ['Éditeur', 'Directeur de la publication', 'publicationDirector'],
  ['Hébergeur', 'Nom', 'hostName'],
  ['Hébergeur', 'Adresse', 'hostAddress'],
  ['Hébergeur', 'Contact', 'hostContact'],
];

const PRIVACY_ROWS: Row[] = [
  ['Responsable de vos données', 'Nom', 'editorName'],
  ['Responsable de vos données', 'Adresse', 'editorAddress'],
  ['Responsable de vos données', 'Contact', 'contactEmail'],
  ['Responsable de vos données', 'Hébergeur', 'hostName'],
  ['Durées de conservation', 'Journaux techniques', 'logRetention'],
  ['Durées de conservation', 'Sauvegardes', 'backupRetention'],
  ['Vos droits', 'Base légale des traitements', 'legalBasis'],
  ['Vos droits', 'Autorité de contrôle compétente', 'supervisoryAuthority'],
  ['Vos droits', 'Pays où se trouvent les données', 'dataCountry'],
  ['Vos droits', 'Délai de réponse aux demandes', 'requestDelay'],
];

const PAGES: [string, Type<unknown>, Row[]][] = [
  ['Mentions légales', LegalNoticeComponent, NOTICE_ROWS],
  ['Confidentialité', PrivacyComponent, PRIVACY_ROWS],
];

const clean = (text: null | string | undefined) => (text ?? '').replace(/\s+/g, ' ').trim();

/** Contenu compris entre le h2 donné et le h2 suivant, quel que soit l'emballage. */
function section(root: HTMLElement, title: string): DocumentFragment {
  const headings = Array.from(root.querySelectorAll('h2'));
  const index = headings.findIndex((h) => clean(h.textContent) === title);
  expect(index, `section « ${title} »`).toBeGreaterThanOrEqual(0);
  const range = document.createRange();
  range.setStartAfter(headings[index]);
  const next = headings[index + 1];
  if (next) range.setEndBefore(next);
  else range.setEnd(root, root.childNodes.length);
  return range.cloneContents();
}

/** Le <dd> qui suit le <dt> du libellé, dans la section. */
function value(root: HTMLElement, title: string, label: string): Element {
  const dt = Array.from(section(root, title).querySelectorAll('dt')).find(
    (t) => clean(t.textContent) === label,
  );
  const dd = dt?.nextElementSibling;
  expect(dd?.tagName, `${title} / ${label}`).toBe('DD');
  return dd!;
}

async function render(component: Type<unknown>) {
  TestBed.configureTestingModule({
    imports: [component],
    providers: [
      provideHttpClient(withInterceptors([authInterceptor])),
      provideHttpClientTesting(),
      provideRouter([]),
    ],
  });
  const toast = vi.spyOn(TestBed.inject(ToastService), 'show').mockImplementation(() => undefined);
  const logout = vi
    .spyOn(TestBed.inject(AuthService), 'logout')
    .mockImplementation(() => undefined);
  const fixture = TestBed.createComponent(component);
  // Pas de whenStable() ici : la lecture de legal.json est encore en attente.
  fixture.detectChanges();
  const http = TestBed.inject(HttpTestingController);
  const root = fixture.nativeElement as HTMLElement;
  const respond = async (body: string, status = 200) => {
    const requests = http.match('/legal.json');
    expect(requests.length, 'GET /legal.json').toBeGreaterThan(0);
    for (const request of requests) {
      expect(request.request.headers.has('Authorization')).toBe(false);
      request.flush(body, { status, statusText: `statut ${status}` });
    }
    await fixture.whenStable();
    fixture.detectChanges();
  };
  return { fixture, logout, respond, root, toast };
}

describe.each(PAGES)('Page « %s »', (title, component, rows) => {
  beforeEach(() => localStorage.clear());
  afterEach(() => {
    vi.restoreAllMocks();
    localStorage.clear();
  });

  it(`SC-PROD-601 — « ${title} » sans session : un seul h1, <main>, retour à l'accueil, liens légaux en bas`, async () => {
    const { respond, root } = await render(component);
    await respond(JSON.stringify(INFO));

    expect(Array.from(root.querySelectorAll('h1'), (h) => clean(h.textContent))).toEqual([title]);
    expect(root.querySelectorAll('main')).toHaveLength(1);
    const back = Array.from(root.querySelectorAll('a')).find((a) =>
      clean(a.textContent).includes('Retour à l’accueil'),
    );
    expect(back?.getAttribute('href')).toBe('/');

    const nav = root.querySelector('tk-legal-links nav[aria-label="Informations légales"]');
    expect(nav, 'liens légaux').not.toBeNull();
    const lastHeading = Array.from(root.querySelectorAll('h2')).at(-1)!;
    expect(lastHeading.compareDocumentPosition(nav!) & Node.DOCUMENT_POSITION_FOLLOWING).not.toBe(
      0,
    );
  });

  it(`SC-PROD-601 — « ${title} » avec une session : même page, session intacte, aucun Authorization`, async () => {
    const encode = (v: object) => btoa(JSON.stringify(v));
    const token = `${encode({ alg: 'none' })}.${encode({ exp: Date.now() / 1000 + 3600 })}.factice`;
    localStorage.setItem('taskora.token', token);
    const { logout, respond, root } = await render(component);
    await respond(JSON.stringify(INFO));

    expect(clean(root.querySelector('h1')?.textContent)).toBe(title);
    expect(logout).not.toHaveBeenCalled();
    expect(localStorage.getItem('taskora.token')).toBe(token);
  });

  it(`SC-PROD-602 — « ${title} » : « Chargement… » pendant la lecture, puis chaque valeur de legal.json`, async () => {
    const { respond, root } = await render(component);

    for (const [sectionTitle, label] of rows) {
      expect(clean(value(root, sectionTitle, label).textContent), label).toBe('Chargement…');
    }

    await respond(JSON.stringify(INFO));

    for (const [sectionTitle, label, key] of rows) {
      // textContent brut (hors bords) : les retours à la ligne de la valeur sont gardés.
      expect(value(root, sectionTitle, label).textContent?.trim(), label).toBe(INFO[key]);
    }
    expect(root.querySelector('a[href^="mailto:"]')).toBeNull();
    expect(clean(root.textContent)).not.toContain('Chargement…');
  });

  it(`SC-PROD-602 — « ${title} » : champs incomplets, « À compléter » pour les seuls manquants`, async () => {
    const present: Key[] = ['editorName', 'hostAddress'];
    const { respond, root } = await render(component);

    await respond(
      JSON.stringify({
        contactEmail: '   ',
        editorName: INFO.editorName,
        hostAddress: INFO.hostAddress,
        hostContact: 12,
      }),
    );

    for (const [sectionTitle, label, key] of rows) {
      expect(clean(value(root, sectionTitle, label).textContent), label).toBe(
        present.includes(key) ? INFO[key] : 'À compléter',
      );
    }
  });

  it.each([
    ['404', '{"error":"Ressource introuvable."}', 404],
    ['401', '{"error":"Non autorisé."}', 401],
    ['index.html en 200', '<!doctype html><html lang="fr"><body></body></html>', 200],
  ])(
    `SC-PROD-602 — « ${title} », %s : partout « À compléter », aucun toast ni déconnexion`,
    async (_label, body, status) => {
      const { logout, respond, root, toast } = await render(component);

      await respond(body, status);

      for (const [sectionTitle, label] of rows) {
        expect(clean(value(root, sectionTitle, label).textContent), label).toBe('À compléter');
      }
      expect(toast).not.toHaveBeenCalled();
      expect(logout).not.toHaveBeenCalled();
    },
  );

  it(`SC-PROD-602 — « ${title} » : du HTML dans une valeur est affiché en texte, aucun élément créé`, async () => {
    const injection = '<img src=x onerror="window.__legalXss=1">';
    const { respond, root } = await render(component);

    await respond(JSON.stringify(Object.fromEntries(Object.keys(INFO).map((k) => [k, injection]))));

    for (const [sectionTitle, label] of rows) {
      const dd = value(root, sectionTitle, label);
      expect(clean(dd.textContent), label).toBe(injection);
      expect(dd.children, label).toHaveLength(0);
    }
    expect(root.querySelector('img')).toBeNull();
    expect((window as { __legalXss?: number }).__legalXss).toBeUndefined();
  });

  describe('éditeur non professionnel', () => {
    const UNPUBLISHED = 'Non publiée (éditeur non professionnel)';
    const editorSection = rows[0][0];
    const address = (root: HTMLElement) => clean(value(root, editorSection, 'Adresse').textContent);

    it.each([
      ['absente', undefined],
      ['vide', '  '],
      ['nulle', null],
    ])(
      `SC-PROD-602 — « ${title} », adresse %s : « Non publiée », les autres champs inchangés`,
      async (_label, editorAddress) => {
        const { respond, root } = await render(component);

        await respond(JSON.stringify({ ...INFO, editorAddress, nonProfessionalEditor: true }));

        for (const [sectionTitle, label, key] of rows) {
          expect(value(root, sectionTitle, label).textContent?.trim(), label).toBe(
            key === 'editorAddress' ? UNPUBLISHED : INFO[key],
          );
        }
      },
    );

    it(`SC-PROD-602 — « ${title} » : les autres champs manquants restent « À compléter »`, async () => {
      const { respond, root } = await render(component);

      await respond('{"nonProfessionalEditor":true}');

      for (const [sectionTitle, label, key] of rows) {
        expect(clean(value(root, sectionTitle, label).textContent), label).toBe(
          key === 'editorAddress' ? UNPUBLISHED : 'À compléter',
        );
      }
    });

    it(`SC-PROD-602 — « ${title} » : une adresse fournie est affichée`, async () => {
      const { respond, root } = await render(component);

      await respond(JSON.stringify({ ...INFO, nonProfessionalEditor: true }));

      expect(address(root)).toBe(clean(INFO.editorAddress));
      expect(root.textContent).not.toContain('Non publiée');
    });

    it.each([false, 'true', 1, null])(
      `SC-PROD-602 — « ${title} », nonProfessionalEditor à %j sans adresse : « À compléter »`,
      async (nonProfessionalEditor) => {
        const { respond, root } = await render(component);

        await respond(JSON.stringify({ ...INFO, editorAddress: undefined, nonProfessionalEditor }));

        expect(address(root)).toBe('À compléter');
        expect(root.textContent).not.toContain('Non publiée');
      },
    );
  });
});

describe('Sessions de l’application mobile', () => {
  afterEach(() => vi.restoreAllMocks());

  it('SC-MOB-028 — « Confidentialité » dit la durée des sessions mobiles et ce qui en est gardé', async () => {
    const { respond, root } = await render(PrivacyComponent);
    await respond(JSON.stringify(INFO));

    expect(clean(section(root, 'Durée des sessions').textContent)).toContain(
      'Sur l’application mobile, une session prend fin après 60 jours sans utilisation, un an au ' +
        'plus après la connexion, ou quand vous changez de mot de passe (une heure plus tard au ' +
        'plus) ; Taskora garde ses dates et les empreintes de ses jetons, supprimées environ ' +
        '30 jours après sa fin.',
    );
  });
});
