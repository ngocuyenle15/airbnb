import { useMemo } from "react";
import { useSelector } from "react-redux";
import { parseJwt } from "@/lib/jwt";
import type { RootState } from "@/store";

/**
 * Identity of the signed-in user (JWT `sub`), or null when signed out.
 *
 * The access token is rotated silently every few minutes. Effects that load a page must depend on
 * this value instead of the token string, otherwise every rotation reloads the page and unmounts
 * whatever the user is typing. Read the current token from authStorage when a request needs it.
 */
export function useAuthSubject(): string | null {
  const token = useSelector((state: RootState) => state.auth.token);
  return useMemo(
    () => (token ? (parseJwt(token)?.sub ?? null) : null),
    [token],
  );
}
