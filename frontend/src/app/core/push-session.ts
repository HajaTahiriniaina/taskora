/**
 * « Push session » record: tells the service worker (/push-sw.js) when the session of the
 * subscribed account ends, so that it stops showing messages after that (SC-PUSH-011).
 * Account id and expiry date only: never the token nor the e-mail. The cache name, the entry and
 * the shape are read by push-sw.js: change both together.
 */
export interface PushSession {
  account: number;
  /** Expiry of the token, in milliseconds */
  expiresAt: number;
}

const CACHE = 'taskora-push';
const ENTRY = '/push-session';

/** The record, or null: absent, unreadable or storage refused by the browser. */
export async function readPushSession(): Promise<null | PushSession> {
  try {
    const response = await (await caches.open(CACHE)).match(ENTRY);
    const value = (await response?.json()) as null | Partial<PushSession> | undefined;
    return typeof value?.account === 'number' && typeof value.expiresAt === 'number'
      ? { account: value.account, expiresAt: value.expiresAt }
      : null;
  } catch {
    return null;
  }
}

export async function writePushSession({ account, expiresAt }: PushSession): Promise<void> {
  try {
    const body = JSON.stringify({ account, expiresAt });
    await (await caches.open(CACHE)).put(ENTRY, new Response(body));
  } catch {
    /* storage refused: the worker behaves as without a record */
  }
}

export async function clearPushSession(): Promise<void> {
  try {
    await (await caches.open(CACHE)).delete(ENTRY);
  } catch {
    /* ignore */
  }
}
