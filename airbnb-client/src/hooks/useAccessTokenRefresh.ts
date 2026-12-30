"use client";

import { useEffect, useRef, useState } from "react";
import { useDispatch } from "react-redux";
import { refreshThunk } from "@/features/auth/authSlice";
import { isJwtExpired } from "@/lib/jwt";
import type { AppDispatch } from "@/store";

/**
 * Renews an expired access token before a route guard decides the user is signed out.
 *
 * The access token lives 15 minutes, the refresh session longer, so an expired token on its own
 * does not mean "sign in again". While the refresh is running `refreshing` is true and guards show
 * a skeleton; only after it failed is the session considered gone. Several components may use this
 * hook at once: refreshThunk shares the single-flight refresh of the API client.
 */
export function useAccessTokenRefresh(token: string | null) {
  const dispatch = useDispatch<AppDispatch>();
  // The token that could not be renewed. Keyed by token so a later login starts clean.
  const [failedToken, setFailedToken] = useState<string | null>(null);
  const inFlightRef = useRef(false);
  const expired = Boolean(token && isJwtExpired(token));
  const refreshing = expired && failedToken !== token;

  useEffect(() => {
    // The store publishes the renewed token before the promise below settles, so without the lock
    // a renewed-but-"expired" token would start another refresh before it is marked as failed.
    if (!token || !refreshing || inFlightRef.current) return;

    inFlightRef.current = true;
    void dispatch(refreshThunk())
      .unwrap()
      .then((payload) => {
        // A device clock running ahead makes even a brand-new token look expired. Give up instead
        // of refreshing in a loop.
        const renewed = (payload as { access_token?: string }).access_token;
        if (!renewed || isJwtExpired(renewed)) {
          setFailedToken(renewed ?? token);
        }
      })
      .catch(() => setFailedToken(token))
      .finally(() => {
        inFlightRef.current = false;
      });
  }, [dispatch, refreshing, token]);

  return { expired, refreshing };
}
