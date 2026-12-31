// Ce que l'application attend de la bibliothèque partagée (projects/core).
import { HttpClient } from '@angular/common/http';
import { HttpTestingController } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { ApiService } from '@taskora/core/api.service';
import { PublicUrls } from '@taskora/core/server-address';

import { jwt, PASSWORD, SERVER, USER } from '../../../testing/fakes';
import { Options, providers, settle, signedIn } from '../../../testing/harness';
import { SessionService } from './session.service';

const BOARDS = `${SERVER}/api/boards`;
const REFUSED = { status: 401, statusText: 'Unauthorized' };

describe('Bibliothèque partagée dans l’application mobile', () => {
  async function start(options: Options = {}) {
    const stores = providers({ secure: signedIn(), ...options });
    const session = TestBed.inject(SessionService);
    await session.restore();
    return {
      ...stores,
      api: TestBed.inject(ApiService),
      http: TestBed.inject(HttpTestingController),
      session,
    };
  }

  it('SC-MOB-012 le client d’API partagé vise le serveur configuré, avec le jeton', async () => {
    const app = await start();

    app.api.boards().subscribe();
    const request = app.http.expectOne(BOARDS);

    expect(request.request.headers.get('Authorization')).toMatch(/^Bearer /);
    request.flush([]);
  });

  it('SC-MOB-012 fichiers et liens copiés : adresse du serveur, jamais https://localhost', async () => {
    await start();
    const urls = TestBed.inject(PublicUrls);

    expect(urls.file('/uploads/a.png')).toBe(`${SERVER}/uploads/a.png`);
    expect(urls.link('/boards/3')).toBe(`${SERVER}/boards/3`);
  });

  it('SC-MOB-011 401 sur une requête quelconque : session expirée, base, profil et page conservés', async () => {
    const app = await start();
    await app.local.write('marqueur', 'saisie non envoyée');
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl');
    let status = 0;

    app.api.boards().subscribe({ error: (e) => (status = e.status) });
    app.http.expectOne(BOARDS).flush({ code: 401 }, REFUSED);
    await settle();

    expect(status).toBe(401);
    expect(app.session.expired()).toBe(true);
    expect(app.session.user()).toBeNull();
    expect(app.secure.values.has('taskora.token')).toBe(false);
    expect(app.secure.values.has('taskora.user')).toBe(true);
    expect(app.local.destroyed).toBe(0);
    await expect(app.local.read('marqueur')).resolves.toBe('saisie non envoyée');
    expect(navigate).not.toHaveBeenCalled();
  });

  it('SC-MOB-011 401 tardif d’une session précédente : la nouvelle session reste ouverte', async () => {
    const app = await start();
    app.api.boards().subscribe({ error: () => undefined });
    const late = app.http.expectOne(BOARDS);
    const done = app.session.login(USER.email, PASSWORD);
    await settle();
    const token = jwt(7200);
    app.http.expectOne(`${SERVER}/api/auth/login`).flush({ token, user: USER });
    await done;

    late.flush({ code: 401 }, REFUSED);
    await settle();

    expect(app.session.expired()).toBe(false);
    expect(app.session.user()).toEqual(USER);
    expect(app.secure.values.get('taskora.token')).toBe(token);
  });

  it('SC-MOB-011 401 d’une autre origine : la session n’est pas concernée', async () => {
    const app = await start();
    const url = 'https://exemple.com/api/boards';

    TestBed.inject(HttpClient)
      .get(url)
      .subscribe({ error: () => undefined });
    app.http.expectOne(url).flush({}, REFUSED);
    await settle();

    expect(app.session.expired()).toBe(false);
    expect(app.session.user()).toEqual(USER);
  });

  it.each([0, 403, 404, 500, 503])(
    'SC-MOB-011 statut %i : la session reste ouverte',
    async (status) => {
      const app = await start();

      app.api.boards().subscribe({ error: () => undefined });
      const request = app.http.expectOne(BOARDS);
      if (status) request.flush({}, { status, statusText: 'Erreur' });
      else request.error(new ProgressEvent('error'));
      await settle();

      expect(app.session.expired()).toBe(false);
      expect(app.secure.values.has('taskora.token')).toBe(true);
    },
  );
});
