import { HttpClient, HttpResponse } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { User } from '@taskora/core/models';
import { API_BASE_URL } from '@taskora/core/server-address';
import { Observable } from 'rxjs';

import { Snapshot } from './local-store';

export interface SessionAnswer {
  /** Absent des serveurs antérieurs à la session longue. */
  refreshToken?: string;
  token: string;
  user: User;
}

/** Routes propres à l'application mobile (docs/specs/application-mobile.md, lots 2 et 3). */
@Injectable({ providedIn: 'root' })
export class MobileApi {
  private readonly base = inject(API_BASE_URL);
  private readonly http = inject(HttpClient);

  login(email: string, password: string): Observable<SessionAnswer> {
    return this.http.post<SessionAnswer>(`${this.base}/auth/login`, {
      email,
      password,
      refresh: true,
    });
  }

  logout(refreshToken: string): Observable<unknown> {
    return this.http.post(`${this.base}/auth/logout`, { refreshToken });
  }

  refresh(refreshToken: string): Observable<SessionAnswer> {
    return this.http.post<SessionAnswer>(`${this.base}/auth/refresh`, { refreshToken });
  }

  /** 304 (rien de changé) arrive comme une erreur de HttpClient. */
  snapshot(boardId: number, etag: null | string): Observable<HttpResponse<Snapshot>> {
    return this.http.get<Snapshot>(`${this.base}/boards/${boardId}/snapshot`, {
      headers: etag ? { 'If-None-Match': etag } : {},
      observe: 'response',
    });
  }
}
