import { useRef, type ReactNode } from "react";
import { useInView } from "../hooks/motion";

/** Content that fades up when it enters the screen. */
export function Reveal({ children, className = "" }: { children: ReactNode; className?: string }) {
  const ref = useRef<HTMLDivElement>(null);
  const seen = useInView(ref);
  return <div ref={ref} className={`reveal ${className}${seen ? "" : " waiting"}`}>{children}</div>;
}
