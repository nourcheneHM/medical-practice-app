/**
 * The practice's logo (public/logo.png): the practice's own artwork (docs/logo-transparent.png), cleaned of its edge
 * fringes and resized. Decorative next to the name « CabinetCare », which carries the text (empty alt). The favicon and
 * the touch icon (public/favicon.png, public/apple-touch-icon.png) come from the same artwork.
 */
export const LOGO_SRC = `${import.meta.env.BASE_URL}logo.png`;

/** Logo alone, sized by its container (CSS). */
export function LogoMark({ className }: { className?: string }) {
  return <img className={className} src={LOGO_SRC} alt="" width={480} height={248} decoding="async" />;
}
