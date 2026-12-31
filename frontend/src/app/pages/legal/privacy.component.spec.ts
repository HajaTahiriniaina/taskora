import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { PrivacyComponent } from './privacy.component';

// SC-PROD-603 : la page dit ce que le code fait. Fragments courts, pas le texte entier.

const clean = (text: null | string | undefined) => (text ?? '').replace(/\s+/g, ' ').trim();

const FACTS: [section: string, fragments: string[]][] = [
  [
    'Les données utilisées',
    [
      'empreinte (bcrypt)',
      'l’historique des actions sur les cartes',
      'même si elle n’a pas de compte',
      'le texte des notifications reçues',
      'l’adresse IP',
      'comptés en mémoire',
      'Une empreinte courte et une adresse IP raccourcie peuvent figurer dans les journaux',
    ],
  ],
  [
    'Qui voit vos données',
    [
      'Les membres d’un tableau',
      'L’éditeur, qui administre le serveur, l’hébergeur et le fournisseur du stockage des fichiers',
      'peuvent techniquement y avoir accès',
      'ni publicité ni outil de mesure',
    ],
  ],
  [
    'Fichiers et liens de partage',
    [
      'stockage compatible S3',
      'commençant par /uploads/',
      'sans se connecter',
      'même si elle a été retirée du tableau',
      'Supprimer un commentaire supprime aussi ses fichiers du stockage',
      'sauf s’ils servent encore ailleurs dans Taskora',
      'Si vous supprimez seulement le fichier joint, il reste dans le stockage tant que le commentaire existe',
      'Un fichier inséré dans une description est supprimé avec la carte, à sa suppression définitive, sauf s’il sert encore ailleurs',
      'Si vous le retirez seulement du texte, il reste dans le stockage',
      'commentaires supprimés avant la mise en place de cette règle',
      'Leur lien continue de fonctionner',
      'demandez leur suppression au contact',
      'peut en garder une copie',
      'quelques minutes en général, jusqu’à un an selon le réglage du stockage',
      'une image venant d’un autre site',
    ],
  ],
  [
    'Archives et corbeille',
    [
      'sans limite de durée',
      'gardé 30 jours',
      'avec ses pièces jointes et les fichiers insérés dans ses textes, sauf ceux qui servent encore ailleurs dans Taskora',
    ],
  ],
  [
    'Notifications du navigateur',
    [
      'qu’avec votre accord',
      'Google, Mozilla, Apple ou Microsoft',
      'est chiffré',
      'ou que vous cliquez sur « Déconnexion »',
      'Si votre session expire sans cela, le contenu des messages n’est plus affiché',
      'un dernier message peut encore parvenir au navigateur',
      'Exception : les messages continuent de s’afficher si vous n’avez pas rouvert Taskora',
      'l’abonnement passe à son compte',
      'passe à son compte au prochain chargement de l’application',
      'D’ici là, cet appareil reçoit encore les notifications du compte précédent',
    ],
  ],
  [
    'Import depuis Trello',
    ['n’est pas conservé', 'jeton Trello en lecture seule', 'ne les enregistre pas'],
  ],
  [
    'Stockage dans votre navigateur',
    [
      'ne dépose aucun cookie',
      'taskora.token',
      'taskora.user',
      'taskora.theme',
      'taskora.card.details',
      'taskora.pushPrompt',
      'effacés à la déconnexion',
    ],
  ],
  ['Durée des sessions', ['7 jours au plus', 'ne ferme pas les sessions ouvertes']],
  [
    'Vos droits',
    [
      'écrivez au contact',
      'traitées à la main',
      'entraîne celle des tableaux dont vous êtes',
      'Les cartes que vous avez créées et les fichiers que vous avez joints aux cartes',
      'Les fichiers joints à vos commentaires disparaissent des tableaux, mais pas du stockage',
      'des extraits de vos commentaires dans les notifications reçues par d’autres membres',
    ],
  ],
];

const DEFINITIONS: [section: string, pairs: [string, string][]][] = [
  [
    'Durées de conservation',
    [
      ['Compte et contenu', 'jusqu’à leur suppression'],
      ['Notifications reçues', 'jusqu’à leur suppression, ou celle de la carte ou du tableau'],
      ['Corbeille', '30 jours'],
      ['Messages envoyés aux navigateurs', 'environ 7 jours après l’envoi'],
      [
        'Messages de notification entre services',
        'environ 30 jours après leur livraison ; sans limite de durée aujourd’hui s’ils n’ont pas pu être livrés',
      ],
      ['Traces techniques des actions (identifiants)', 'sans limite de durée aujourd’hui'],
      [
        'Traces d’inscription et de changement de profil (nom, adresse e-mail)',
        'plus conservés une fois l’inscription traitée ; ceux enregistrés avant la mise en place de cette règle, ou dont le traitement n’a pas abouti, restent jusqu’à leur effacement par l’éditeur',
      ],
      ['Journaux techniques', 'À compléter'],
      ['Sauvegardes', 'À compléter'],
    ],
  ],
  [
    'Vos droits',
    [
      ['Base légale des traitements', 'À compléter'],
      ['Autorité de contrôle compétente', 'À compléter'],
      ['Pays où se trouvent les données', 'À compléter'],
      ['Délai de réponse aux demandes', 'À compléter'],
    ],
  ],
];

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

/** La page, avec la réponse de legal.json ; sans réponse, la lecture reste en attente. */
function render(legalJson?: string): HTMLElement {
  TestBed.configureTestingModule({
    imports: [PrivacyComponent],
    providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
  });
  const fixture = TestBed.createComponent(PrivacyComponent);
  fixture.detectChanges();
  const requests = TestBed.inject(HttpTestingController).match('/legal.json');
  if (legalJson !== undefined) {
    expect(requests).toHaveLength(1);
    requests[0].flush(legalJson);
    fixture.detectChanges();
  }
  return fixture.nativeElement as HTMLElement;
}

describe('PrivacyComponent', () => {
  it('SC-PROD-603 — introduction : objet de la page et points « À compléter »', () => {
    const text = clean(render().textContent);

    expect(text).toContain('les données que Taskora utilise');
    expect(text).toContain('restent à préciser par l’éditeur');
  });

  it('SC-PROD-603 — les sections attendues, en h2 et dans l’ordre', () => {
    const titles = Array.from(render().querySelectorAll('h2'), (h) => clean(h.textContent));

    expect(titles).toEqual([
      'Responsable de vos données',
      'Les données utilisées',
      'Qui voit vos données',
      'Fichiers et liens de partage',
      'Archives et corbeille',
      'Notifications du navigateur',
      'Import depuis Trello',
      'Stockage dans votre navigateur',
      'Durée des sessions',
      'Durées de conservation',
      'Vos droits',
    ]);
  });

  it.each(FACTS)('SC-PROD-603 — « %s » : les faits clés', (title, fragments) => {
    const text = clean(section(render(), title).textContent);

    for (const fragment of fragments) expect(text).toContain(fragment);
  });

  it('SC-PROD-603 — les affirmations fausses ne figurent plus', () => {
    const text = clean(render().textContent);

    // Les messages non livrés ne sont pas purgés au bout de 30 jours.
    expect(text).not.toContain('Messages techniques entre services');
    // Seul le bouton « Déconnexion » supprime l'abonnement, pas l'expiration de la session.
    expect(text).not.toContain('ou que vous vous déconnectez');
  });

  it.each(DEFINITIONS)(
    'SC-PROD-603 — « %s », legal.json vide : libellés, valeurs et « À compléter »',
    (title, pairs) => {
      const terms = Array.from(section(render('{}'), title).querySelectorAll('dt'), (dt) => [
        clean(dt.textContent),
        clean(dt.nextElementSibling?.textContent),
      ]);

      expect(terms).toEqual(pairs);
    },
  );
});
