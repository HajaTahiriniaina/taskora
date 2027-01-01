import { Routes } from '@angular/router';

import { sessionGuard } from './core/session.guard';

export const routes: Routes = [
  {
    loadComponent: () => import('./pages/login/login.page').then((m) => m.LoginPage),
    path: 'connexion',
  },
  {
    canActivate: [sessionGuard],
    loadComponent: () => import('./pages/boards/boards.page').then((m) => m.BoardsPage),
    path: 'tableaux',
  },
  {
    canActivate: [sessionGuard],
    loadComponent: () => import('./pages/board/board.page').then((m) => m.BoardPage),
    path: 'tableaux/:board',
  },
  {
    canActivate: [sessionGuard],
    loadComponent: () => import('./pages/card/card.page').then((m) => m.CardPage),
    path: 'tableaux/:board/cartes/:card',
  },
  // Sans session aussi : la preuve du chiffrement se joue sur une version sans serveur.
  {
    loadComponent: () => import('./pages/settings/settings.page').then((m) => m.SettingsPage),
    path: 'reglages',
  },
  { path: '', pathMatch: 'full', redirectTo: 'tableaux' },
  { path: '**', redirectTo: 'tableaux' },
];
