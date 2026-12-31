import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';

import { SessionService } from './session.service';

export const authInterceptor: HttpInterceptorFn = (request, next) =>
  next(inject(SessionService).authorize(request));
