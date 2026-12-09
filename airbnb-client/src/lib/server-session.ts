/**
 * Keeps the frontend-domain gating cookie (/api/session, used by src/proxy.ts) in step with the
 * in-memory access token. Best effort: if it fails, the proxy just sends the user through /login.
 */
let lastSyncedToken: string | null = null;
let inFlight: {
  seq: number;
  token: string;
  promise: Promise<boolean>;
  controller: AbortController;
} | null = null;
// Bumped by clearServerSession(). A sync started before a logout must not set the cookie again
// after the DELETE (that would keep the previous user's admin/host shell reachable).
let generation = 0;
let syncSeq = 0;

/** Resolves true when the server holds a gating cookie for this token (or gating is off). */
export function syncServerSession(token: string): Promise<boolean> {
  if (typeof window === "undefined") return Promise.resolve(false);
  if (token === lastSyncedToken) return Promise.resolve(true);
  if (inFlight?.token === token) return inFlight.promise;

  inFlight?.controller.abort();

  const startedIn = generation;
  const seq = ++syncSeq;
  const controller = new AbortController();
  const promise = fetch("/api/session", {
    method: "POST",
    headers: { Authorization: `Bearer ${token}` },
    credentials: "same-origin",
    cache: "no-store",
    signal: controller.signal,
  })
    .then(async (response) => {
      if (startedIn !== generation) {
        // Logged out meanwhile: the response may still have set the cookie. Drop it.
        await clearCookie();
        return false;
      }
      if (seq !== syncSeq) {
        // Superseded by a newer token sync: do not overwrite lastSyncedToken.
        return false;
      }
      if (response.ok) lastSyncedToken = token;
      return response.ok;
    })
    .catch(() => false)
    .finally(() => {
      if (inFlight?.seq === seq) inFlight = null;
    });
  inFlight = { seq, token, promise, controller };
  return promise;
}

function clearCookie() {
  return fetch("/api/session", {
    method: "DELETE",
    credentials: "same-origin",
    cache: "no-store",
  })
    .then(() => undefined)
    .catch(() => undefined);
}

export function clearServerSession(): Promise<void> {
  generation += 1;
  lastSyncedToken = null;
  inFlight?.controller.abort();
  inFlight = null;
  if (typeof window === "undefined") return Promise.resolve();
  return clearCookie();
}
