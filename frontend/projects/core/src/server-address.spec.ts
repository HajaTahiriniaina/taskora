import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Provider } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { ApiService } from './api.service';
import { API_BASE_URL, PUBLIC_ORIGINS, PublicUrls } from './server-address';

const SERVER = 'https://taskora.test';

describe('Adresse du serveur', () => {
  function setup(providers: Provider[] = []) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), ...providers],
    });
    return {
      api: TestBed.inject(ApiService),
      http: TestBed.inject(HttpTestingController),
      urls: TestBed.inject(PublicUrls),
    };
  }

  const onServer = [
    { provide: API_BASE_URL, useValue: `${SERVER}/api` },
    { provide: PUBLIC_ORIGINS, useValue: { files: SERVER, links: SERVER } },
  ];

  it('SC-MOB-012 — web : sans réglage, /api en même origine', () => {
    const { api, http } = setup();

    api.me().subscribe();

    http.expectOne({ method: 'GET', url: '/api/me' }).flush({});
  });

  it('SC-MOB-012 — mobile : le client d’API appelle l’adresse fournie', () => {
    const { api, http } = setup(onServer);

    api.board(3).subscribe();

    http.expectOne({ method: 'GET', url: `${SERVER}/api/boards/3` }).flush({});
  });

  it('SC-MOB-012 — web : fichiers relatifs inchangés, liens copiés sur l’adresse de la page', () => {
    const { urls } = setup();

    expect(urls.file('/uploads/ab/plan.png')).toBe('/uploads/ab/plan.png');
    expect(urls.link('/boards/3?card=5')).toBe(`${location.origin}/boards/3?card=5`);
  });

  it('SC-MOB-012 — mobile : fichiers et liens sur l’adresse du serveur', () => {
    const { urls } = setup(onServer);

    expect(urls.file('/uploads/ab/plan.png')).toBe(`${SERVER}/uploads/ab/plan.png`);
    expect(urls.link('/boards/3?card=5')).toBe(`${SERVER}/boards/3?card=5`);
  });

  it.each([
    'https://exemple.com/uploads/a.png',
    '//exemple.com/uploads/a.png',
    '/boards/3',
    'uploads/a.png',
    'data:image/png;base64,AAAA',
    '',
  ])('SC-MOB-012 — mobile : « %s » n’est pas un fichier de Taskora, inchangé', (url) => {
    expect(setup(onServer).urls.file(url)).toBe(url);
  });
});
