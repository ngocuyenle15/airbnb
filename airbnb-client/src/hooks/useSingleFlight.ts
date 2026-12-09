"use client";

import { useCallback, useEffect, useRef, useState } from "react";

/**
 * Guards a mutation against double clicks / double submits.
 *
 * `pending` state alone is not enough: two clicks can land before React re-renders the disabled
 * button, so the lock is a ref that is checked and set synchronously. A second call while one is
 * in flight resolves to `undefined` without running `action`.
 *
 * Pass `{ keepLockedOnSuccess: true }` when a successful `action` navigates away (e.g. ends with
 * `window.location.assign`), so the button stays locked while the browser leaves the page.
 */
export function useSingleFlight() {
  const lockRef = useRef(false);
  const [pending, setPending] = useState(false);

  const run = useCallback(
    async <T>(
      action: () => Promise<T>,
      options?: { keepLockedOnSuccess?: boolean },
    ): Promise<T | undefined> => {
      if (lockRef.current) return undefined;
      lockRef.current = true;
      setPending(true);
      let succeeded = false;
      try {
        const result = await action();
        succeeded = true;
        return result;
      } finally {
        if (!(succeeded && options?.keepLockedOnSuccess)) {
          lockRef.current = false;
          setPending(false);
        }
      }
    },
    [],
  );

  // A page restored from the back-forward cache (e.g. Back from VNPAY) keeps its JS state, so a
  // lock held "while navigating away" would leave the button disabled forever. Release it.
  useEffect(() => {
    const onPageShow = (event: PageTransitionEvent) => {
      if (!event.persisted) return;
      lockRef.current = false;
      setPending(false);
    };
    window.addEventListener("pageshow", onPageShow);
    return () => window.removeEventListener("pageshow", onPageShow);
  }, []);

  return { run, pending };
}
