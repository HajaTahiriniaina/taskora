import { Routes } from '@angular/router';

import { authGuard, expiredSessionGuard, guestGuard, registerGuard } from './core/auth.guard';

export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    canActivate: [expiredSessionGuard, guestGuard],
    loadComponent: () =>
      import('./pages/landing/landing.component').then((m) => m.LandingComponent),
  },
  {
    path: 'login',
    canActivate: [expiredSessionGuard, guestGuard],
    loadComponent: () => import('./pages/auth/login.component').then((m) => m.LoginComponent),
  },
  {
    path: 'register',
    canActivate: [expiredSessionGuard, registerGuard],
    loadComponent: () => import('./pages/auth/register.component').then((m) => m.RegisterComponent),
  },
  {
    loadComponent: () =>
      import('./pages/auth/reset-password.component').then((m) => m.ResetPasswordComponent),
    path: 'reset-password',
  },
  {
    loadComponent: () =>
      import('./pages/legal/legal-notice.component').then((m) => m.LegalNoticeComponent),
    path: 'mentions-legales',
  },
  {
    loadComponent: () => import('./pages/legal/privacy.component').then((m) => m.PrivacyComponent),
    path: 'confidentialite',
  },
  {
    path: '',
    canActivate: [expiredSessionGuard, authGuard],
    loadComponent: () => import('./pages/shell/shell.component').then((m) => m.ShellComponent),
    children: [
      {
        path: 'boards',
        loadComponent: () =>
          import('./pages/dashboard/dashboard.component').then((m) => m.DashboardComponent),
      },
      {
        path: 'boards/:id',
        loadComponent: () => import('./pages/board/board.component').then((m) => m.BoardComponent),
      },
      {
        path: 'profile',
        loadComponent: () =>
          import('./pages/profile/profile.component').then((m) => m.ProfileComponent),
      },
    ],
  },
  {
    loadComponent: () =>
      import('./pages/not-found/not-found.component').then((m) => m.NotFoundComponent),
    path: '**',
  },
];
