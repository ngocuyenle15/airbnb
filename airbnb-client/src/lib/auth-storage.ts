export const ACCESS_TOKEN_KEY = "access_token";
export const REFRESH_TOKEN_KEY = "refresh_token";
export const AUTH_USER_KEY = "auth_user";

const isBrowser = () => typeof window !== "undefined";
let authRevision = 0;

// Access token lives ONLY in memory (review finding F1): a token in localStorage is readable by any
// injected script. After a reload the app restores the session through /users/auth/refresh, which
// uses the HttpOnly refresh_token cookie (see provider.tsx -> restoreSessionThunk).
let accessTokenInMemory: string | null = null;

// One-time cleanup of tokens written by older builds.
if (isBrowser()) {
  try {
    localStorage.removeItem(ACCESS_TOKEN_KEY);
    localStorage.removeItem(REFRESH_TOKEN_KEY);
  } catch {
    // storage may be unavailable (private mode); nothing to clean
  }
}

// S3: browser storage written on behalf of the signed-in user. Notification titles/bodies
// (bookings, refunds, complaints) and private trip notes must not outlive the session on a
// shared computer.
export const NOTIFICATION_CACHE_KEY_PREFIX = "airbnb:notifications:bell-cache";
export const TRIP_NOTES_KEY_PREFIX = "airbnb:trip-notes:";
// Checkout idempotency keys (sessionStorage) are random UUIDs, not personal data, and are kept:
// dropping them on a session expiry would let the re-logged-in guest create a duplicate hold.
const LEGACY_USER_KEYS = ["temp_username"];

function removeKeys(storage: Storage, shouldRemove: (key: string) => boolean) {
  const keys: string[] = [];
  for (let index = 0; index < storage.length; index += 1) {
    const key = storage.key(index);
    if (key && shouldRemove(key)) keys.push(key);
  }
  for (const key of keys) storage.removeItem(key);
}

/**
 * Removes user-scoped data from localStorage and sessionStorage.
 *
 * Trip notes are only removed on an explicit logout (`includeTripNotes`): they are the user's own
 * content, and losing them because the session silently expired would be data loss.
 */
export function purgeUserScopedStorage({
  includeTripNotes = false,
}: {
  includeTripNotes?: boolean;
} = {}) {
  if (!isBrowser()) return;
  const isUserScoped = (key: string) =>
    key.startsWith(NOTIFICATION_CACHE_KEY_PREFIX) ||
    LEGACY_USER_KEYS.includes(key) ||
    (includeTripNotes && key.startsWith(TRIP_NOTES_KEY_PREFIX));
  for (const storage of [window.localStorage, window.sessionStorage]) {
    try {
      removeKeys(storage, isUserScoped);
    } catch {
      // storage unavailable (private mode): nothing persisted to purge
    }
  }
}

type StoredAuthValue = string | number | boolean | null | undefined;

export type StoredAuthUser = {
  id?: string;
  email?: string;
  name?: string;
  avatarUrl?: string | null;
  fullName?: string;
  firstName?: string;
  lastName?: string;
  dateOfBirth?: string;
  gender?: string;
  bio?: string;
  isHost?: boolean;
  [key: string]: StoredAuthValue;
};

/**
 * Boundary nhỏ bao quanh browser storage.
 *
 * Auth state đang tồn tại ở hai nơi:
 * - localStorage giúp session còn dùng được sau khi refresh trang
 * - Redux giúp UI phản ứng ngay trong render tree hiện tại
 *
 * Gom storage access vào đây để token key và JSON parsing không bị rải khắp
 * component/interceptor. Nếu sau này đổi security policy và không lưu access
 * token trong localStorage nữa, đây là file chính cần sửa.
 */
export const authStorage = {
  getRevision: () => authRevision,

  getAccessToken: () => {
    if (!isBrowser()) return null;

    return accessTokenInMemory;
  },

  setAccessToken: (token: string | null | undefined) => {
    if (!isBrowser()) return;

    if (token) {
      accessTokenInMemory = token;
      // Runtime flow:
      // interceptor refresh token -> storage ghi token mới -> provider hydrate
      // Redux -> UI và các request sau nhìn thấy session mới.
      //
      // Nếu thiếu event này, localStorage đã đúng nhưng Redux có thể vẫn giữ
      // auth state cũ cho tới khi reload toàn bộ trang.
      window.dispatchEvent(new CustomEvent("auth-token-refreshed"));
      return;
    }

    accessTokenInMemory = null;
  },

  getRefreshToken: () => {
    if (!isBrowser()) return null;

    // Backend hiện dùng httpOnly cookie refresh_token, nên JavaScript phía
    // frontend thường không đọc được refresh token thật. Helper này chỉ hỗ trợ
    // trường hợp legacy/non-httpOnly storage nếu sau này có. Không thấy token ở
    // đây không chứng minh cookie bị thiếu; kết quả /refresh mới là nguồn đúng.
    // The refresh token is an HttpOnly cookie and is never readable or stored by JavaScript.
    return null;
  },

  setRefreshToken: (token: string | null | undefined) => {
    if (!isBrowser()) return;

    // Intentionally a no-op: refresh tokens must stay in the HttpOnly cookie.
    void token;
  },

  getUser: <TUser extends StoredAuthUser = StoredAuthUser>() => {
    if (!isBrowser()) return null;

    try {
      const raw = localStorage.getItem(AUTH_USER_KEY);
      return raw ? (JSON.parse(raw) as TUser) : null;
    } catch {
      return null;
    }
  },

  setUser: (user: StoredAuthUser | null | undefined) => {
    if (!isBrowser()) return;

    try {
      if (user) {
        localStorage.setItem(AUTH_USER_KEY, JSON.stringify(user));
        return;
      }

      localStorage.removeItem(AUTH_USER_KEY);
    } catch {
      // storage may be unavailable (private mode or quota exceeded)
    }
  },

  saveAuth: ({
    token,
    user,
  }: {
    token?: string | null;
    user?: StoredAuthUser | null;
  }) => {
    if (token !== undefined) {
      authStorage.setAccessToken(token);
    }

    if (user !== undefined) {
      authStorage.setUser(user);
    }
  },

  clearAuth: () => {
    if (!isBrowser()) return;

    authRevision += 1;

    // Hàm này chỉ clear auth state do frontend sở hữu. Nó không thể xóa
    // httpOnly refresh cookie; muốn làm vậy cần backend logout endpoint để
    // expire cookie. Nếu logout cần invalidate refresh token phía server, hãy
    // gọi API đó trước khi clear UI state local.
    accessTokenInMemory = null;
    try {
      localStorage.removeItem(AUTH_USER_KEY);
    } catch {
      // storage may be unavailable (private mode)
    }
    purgeUserScopedStorage();
  },
};
