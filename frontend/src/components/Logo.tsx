/**
 * The practice's logo (two wings, the ribbon and the red cross), redrawn as a vector from the image supplied by the
 * practice, in its own colours. Decorative next to the name « CabinetCare », which carries the text. The same drawing is
 * in public/favicon.svg and public/logo.svg.
 */
export const LOGO_COLORS = { wingLight: "#1BB4D4", wingDark: "#0E7FA0", ribbonGreen: "#5BC17F", ribbonTeal: "#14979B", cross: "#F03A47" };

export function LogoArt() {
  const c = LOGO_COLORS;
  const wing = (
    <>
      <path fill={c.wingLight} d="M62 150C96 300 250 340 420 356C590 372 690 470 714 776C640 650 520 560 380 520C230 478 120 380 62 150Z" />
      <path fill={c.wingDark} d="M36 410C190 476 370 486 520 498C640 510 702 620 714 776C590 792 470 784 380 756C460 744 540 728 600 708C470 706 330 690 214 640C330 628 430 616 492 606C320 592 150 528 36 410Z" />
    </>
  );
  return (
    <>
      {wing}
      <g transform="translate(1731 0) scale(-1 1)">{wing}</g>
      <path fill={c.ribbonTeal} d="M958 34C1112 104 1156 258 1104 352C1064 424 994 472 916 500L948 528C1042 492 1124 432 1154 340C1194 214 1120 86 958 34Z" />
      <path fill="none" stroke={c.ribbonGreen} strokeWidth="52" strokeLinecap="round" d="M782 40C662 112 612 262 662 382C722 522 958 560 988 690C1008 790 934 858 866 898" />
      <path fill={c.wingLight} d="M806 586C730 642 718 792 860 904C792 800 792 684 846 616Z" />
      <rect fill={c.cross} x="815" y="110" width="110" height="305" rx="14" />
      <rect fill={c.cross} x="718" y="212" width="310" height="106" rx="14" />
    </>
  );
}

/** Logo alone, sized by its container (CSS). */
export function LogoMark({ className }: { className?: string }) {
  return (
    <svg className={className} viewBox="0 0 1731 935" aria-hidden="true" focusable="false">
      <LogoArt />
    </svg>
  );
}
