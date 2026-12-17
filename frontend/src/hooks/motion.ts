import { useEffect, useLayoutEffect, useRef, useState, type RefObject } from "react";

/** False when the visitor asked for less motion, and where media queries do not exist (tests): the final state shows at once. */
export const motionAllowed = () => typeof window.matchMedia === "function" && !window.matchMedia("(prefers-reduced-motion: reduce)").matches;

/** True once the element has entered the screen; true from the start without motion. */
export function useInView(ref: RefObject<Element | null>): boolean {
  const [seen, setSeen] = useState(() => !motionAllowed() || typeof IntersectionObserver === "undefined");
  useEffect(() => {
    if (seen || !ref.current) return;
    const io = new IntersectionObserver(([e]) => e.isIntersecting && setSeen(true), { rootMargin: "0px 0px -8% 0px" });
    io.observe(ref.current);
    return () => io.disconnect();
  }, [ref, seen]);
  return seen;
}

/** A new page fades in. Opacity only: a transform would move the dialogs, which are fixed to the window. */
export function usePageFade(ref: RefObject<HTMLElement | null>, pathname: string) {
  const first = useRef(true);
  useLayoutEffect(() => {
    if (!first.current && motionAllowed()) ref.current?.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 450, easing: "cubic-bezier(0.22, 1, 0.36, 1)" });
    first.current = false;
  }, [ref, pathname]);
}
