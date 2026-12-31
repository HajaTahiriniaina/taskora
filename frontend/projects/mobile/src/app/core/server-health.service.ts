import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { SERVER_TIMEOUT_MS, SERVER_URL } from './server-url';

export type ServerHealth = 'not-configured' | 'ok' | 'unavailable' | 'unreachable';

@Injectable({ providedIn: 'root' })
export class ServerHealthService {
  private readonly http = inject(HttpClient);
  private readonly server = inject(SERVER_URL);

  async check(): Promise<ServerHealth> {
    if (!this.server) {
      return 'not-configured';
    }
    try {
      await firstValueFrom(
        this.http.get(`${this.server}/api/health`, { timeout: SERVER_TIMEOUT_MS }),
      );
      return 'ok';
    } catch (error) {
      return error instanceof HttpErrorResponse && error.status > 0 ? 'unavailable' : 'unreachable';
    }
  }
}
