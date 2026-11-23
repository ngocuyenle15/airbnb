import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, describe, expect, it } from "vitest";
import { useSingleFlight } from "./useSingleFlight";

// React only enables act() warnings-free mode when this flag is set.
(
  globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

type Api = ReturnType<typeof useSingleFlight>;

function renderHook() {
  const ref: { current: Api | null } = { current: null };
  function Probe() {
    ref.current = useSingleFlight();
    return null;
  }
  const container = document.createElement("div");
  const root = createRoot(container);
  act(() => root.render(<Probe />));
  cleanups.push(() => act(() => root.unmount()));
  return ref as { current: Api };
}

const cleanups: Array<() => void> = [];
afterEach(() => {
  while (cleanups.length) cleanups.pop()?.();
});

function deferred() {
  let resolve!: () => void;
  let reject!: (error: unknown) => void;
  const promise = new Promise<void>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

describe("useSingleFlight", () => {
  it("ignores a second call while the first is in flight (double click)", async () => {
    const hook = renderHook();
    const gate = deferred();
    let calls = 0;
    const action = async () => {
      calls += 1;
      await gate.promise;
    };

    let first!: Promise<unknown>;
    let second!: Promise<unknown>;
    act(() => {
      // Both clicks land before React re-renders: the ref lock must still block the second.
      first = hook.current.run(action);
      second = hook.current.run(action);
    });
    expect(calls).toBe(1);
    expect(hook.current.pending).toBe(true);
    await expect(second).resolves.toBeUndefined();

    await act(async () => {
      gate.resolve();
      await first;
    });
    expect(hook.current.pending).toBe(false);

    await act(async () => {
      await hook.current.run(action);
    });
    expect(calls).toBe(2);
  });

  it("releases the lock after a failure so the user can retry", async () => {
    const hook = renderHook();
    await act(async () => {
      await expect(
        hook.current.run(async () => {
          throw new Error("boom");
        }),
      ).rejects.toThrow("boom");
    });
    expect(hook.current.pending).toBe(false);

    let ran = false;
    await act(async () => {
      await hook.current.run(async () => {
        ran = true;
      });
    });
    expect(ran).toBe(true);
  });

  it("stays locked after success when the page is navigating away", async () => {
    const hook = renderHook();
    await act(async () => {
      await hook.current.run(async () => "ok", { keepLockedOnSuccess: true });
    });
    expect(hook.current.pending).toBe(true);

    let ran = false;
    await act(async () => {
      await hook.current.run(async () => {
        ran = true;
      });
    });
    expect(ran).toBe(false);
  });
});
