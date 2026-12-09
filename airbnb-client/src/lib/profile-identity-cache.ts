export type ProfileIdentity = {
  fullName?: string;
  avatarUrl?: string;
};

const CACHE_PREFIX = "airbnb:profile:identity:";
const memoryCache = new Map<string, ProfileIdentity>();

const normalizeKey = (value: string) => value.trim();

const readStorage = (key: string) => {
  if (typeof window === "undefined") return null;

  try {
    const raw = window.sessionStorage.getItem(`${CACHE_PREFIX}${key}`);
    if (!raw) return null;

    const parsed = JSON.parse(raw) as ProfileIdentity;
    if (!parsed || typeof parsed !== "object") return null;

    return {
      fullName:
        typeof parsed.fullName === "string"
          ? parsed.fullName.trim()
          : undefined,
      avatarUrl:
        typeof parsed.avatarUrl === "string"
          ? parsed.avatarUrl.trim()
          : undefined,
    } satisfies ProfileIdentity;
  } catch {
    return null;
  }
};

export const getCachedProfileIdentity = (key: string) => {
  const normalizedKey = normalizeKey(key);
  if (!normalizedKey) return null;

  const memoryValue = memoryCache.get(normalizedKey);
  if (memoryValue) return memoryValue;

  const storedValue = readStorage(normalizedKey);
  if (storedValue) memoryCache.set(normalizedKey, storedValue);
  return storedValue;
};

export const setCachedProfileIdentity = (
  key: string,
  identity: ProfileIdentity,
) => {
  const normalizedKey = normalizeKey(key);
  if (!normalizedKey) return;

  const nextIdentity: ProfileIdentity = {
    fullName:
      typeof identity.fullName === "string" && identity.fullName.trim()
        ? identity.fullName.trim()
        : undefined,
    avatarUrl:
      typeof identity.avatarUrl === "string" && identity.avatarUrl.trim()
        ? identity.avatarUrl.trim()
        : undefined,
  };

  memoryCache.set(normalizedKey, nextIdentity);

  if (typeof window === "undefined") return;
  try {
    window.sessionStorage.setItem(
      `${CACHE_PREFIX}${normalizedKey}`,
      JSON.stringify(nextIdentity),
    );
  } catch {
    // The in-memory cache remains available when browser storage is unavailable.
  }
};
