import { Routes } from '@angular/router';

import { sessionGuard } from './core/session.guard';

export const routes: Routes = [
  {
    loadComponent: () => import('./pages/login/login.page').then((m) => m.LoginPage),
    path: 'connexion',
  },
  {
    canActivate: [sessionGuard],
    loadComponent: () => import('./pages/account/account.page').then((m) => m.AccountPage),
    path: 'compte',
  },
  {
    loadComponent: () => import('./pages/control/control.page').then((m) => m.ControlPage),
    path: 'controle',
  },
  { path: '', pathMatch: 'full', redirectTo: 'compte' },
  { path: '**', redirectTo: 'compte' },
];
