import { useEffect, useRef, useState, type ComponentType } from "react";
import { Pause, Play } from "lucide-react";
import stillDark from "../assets/cross-dark.webp";
import stillLight from "../assets/cross-light.webp";
import { t } from "../i18n";

/** The live cross needs a wide screen, motion allowed and WebGL 2. Elsewhere three.js is not even downloaded. */
function canRunLive() {
  return typeof window.matchMedia === "function"
    && window.matchMedia("(min-width: 861px) and (prefers-reduced-motion: no-preference)").matches
    && !!document.createElement("canvas").getContext("webgl2");
}

/** The frosted-glass medical cross. Decorative; the still image stays whenever the live one cannot run or load. */
export function HeroCross() {
  const ref = useRef<HTMLDivElement>(null);
  const [Live, setLive] = useState<ComponentType<{ paused: boolean; active: boolean }> | null>(null);
  const [paused, setPaused] = useState(false);
  const [visible, setVisible] = useState(true);
  useEffect(() => {
    if (!canRunLive()) return;
    let left = false;
    import("./GlassCross").then((m) => { if (!left) setLive(() => m.default); }, () => { /* the still image stays */ });
    // Off the screen, it stops drawing.
    const io = new IntersectionObserver(([e]) => setVisible(e.isIntersecting));
    io.observe(ref.current!);
    return () => { left = true; io.disconnect(); };
  }, []);
  return (
    <div className="cross" ref={ref}>
      {/* The style sheet shows the one of the theme; lazy, so the hidden one is not downloaded. */}
      {[stillLight, stillDark].map((src) => <img key={src} src={src} alt="" width={720} height={720} loading="lazy" decoding="async" />)}
      {/* Over the still image, in the same pose: the swap does not show. */}
      {Live && <Live paused={paused} active={visible} />}
      {Live && (
        <button type="button" className="iconbtn" onClick={() => setPaused(!paused)} aria-label={paused ? t("Reprendre l'animation") : t("Mettre l'animation en pause")} title={paused ? t("Reprendre l'animation") : t("Mettre l'animation en pause")}>
          {paused ? <Play size={15} /> : <Pause size={15} />}
        </button>
      )}
    </div>
  );
}
