/**
 * Decorative illustration of the landing page: a patient file, the booking calendar with a chosen slot, the reminder
 * e-mail and the protected record, drawn in the palette of the site. Purely decorative (aria-hidden): the text of the page
 * carries the information. No external image is loaded.
 */
export function HeroIllustration() {
  const leaf = "var(--leaf)";
  const deep = "var(--ill-deep)";
  const mint = "var(--mint)";
  const sun = "var(--ill-sun)";
  const apricot = "var(--ill-coral)";
  const line = "var(--ill-line)";
  return (
    <svg className="lp-illustration" viewBox="0 0 520 440" role="presentation" aria-hidden="true" focusable="false">
      {/* Background shapes */}
      <path d="M78 214c0-98 78-170 186-170 112 0 202 64 202 168 0 112-86 196-206 196-110 0-182-84-182-194z" fill={mint} className="ill-blob" />
      <circle cx="430" cy="92" r="46" fill={sun} />
      <circle cx="74" cy="356" r="30" fill={apricot} opacity="0.7" />
      <g fill={leaf} opacity="0.45">
        {[0, 1, 2, 3].map((r) => [0, 1, 2, 3, 4].map((c) => <circle key={`${r}-${c}`} cx={28 + c * 14} cy={70 + r * 14} r="2.2" />))}
      </g>
      <g fill={leaf} opacity="0.35">
        {[0, 1, 2].map((r) => [0, 1, 2, 3].map((c) => <circle key={`b${r}-${c}`} cx={438 + c * 14} cy={330 + r * 14} r="2.2" />))}
      </g>

      {/* Patient file (clipboard) */}
      <g transform="translate(150 70)">
        <rect x="0" y="0" width="196" height="250" rx="18" fill="var(--ill-paper)" stroke={line} strokeWidth="2" />
        <rect x="64" y="-12" width="68" height="26" rx="9" fill={deep} />
        <rect x="18" y="30" width="160" height="56" rx="12" fill={mint} opacity="0.6" />
        <circle cx="46" cy="58" r="16" fill="var(--ill-paper)" />
        <circle cx="46" cy="53" r="6" fill={leaf} />
        <path d="M35 68c2-7 7-10 11-10s9 3 11 10" fill={leaf} />
        <rect x="72" y="46" width="84" height="8" rx="4" fill={deep} opacity="0.75" />
        <rect x="72" y="62" width="60" height="7" rx="3.5" fill={leaf} opacity="0.7" />
        <path d="M18 128h34l10-22 14 42 12-28 8 8h82" fill="none" stroke={leaf} strokeWidth="4" strokeLinecap="round" strokeLinejoin="round" />
        {[168, 188, 208].map((y, i) => (
          <g key={y}>
            <circle cx="26" cy={y} r="5" fill={i === 2 ? apricot : leaf} />
            <rect x="40" y={y - 4} width={i === 1 ? 96 : 128} height="8" rx="4" fill={line} />
          </g>
        ))}
      </g>

      {/* Booking calendar with a chosen slot */}
      <g transform="translate(300 176)">
        <rect x="0" y="0" width="176" height="160" rx="16" fill="var(--ill-paper)" stroke={line} strokeWidth="2" />
        <rect x="0" y="0" width="176" height="38" rx="16" fill={leaf} />
        <rect x="0" y="22" width="176" height="16" fill={leaf} />
        <rect x="16" y="14" width="72" height="9" rx="4.5" fill="var(--ill-paper)" opacity="0.9" />
        {[0, 1, 2].map((r) => [0, 1, 2, 3].map((c) => {
          const picked = r === 1 && c === 2;
          return <rect key={`s${r}-${c}`} x={14 + c * 39} y={52 + r * 34} width="32" height="24" rx="7" fill={picked ? deep : "var(--ill-paper)"} stroke={picked ? deep : mint} strokeWidth="2" />;
        }))}
        <path d="M100 98l5 5 9-10" fill="none" stroke="var(--on-fill)" strokeWidth="3" strokeLinecap="round" strokeLinejoin="round" />
      </g>

      {/* Reminder e-mail */}
      <g transform="translate(58 250)"><g className="ill-float">
        <rect x="0" y="0" width="150" height="62" rx="14" fill="var(--ill-paper)" stroke={line} strokeWidth="2" />
        <rect x="12" y="13" width="36" height="36" rx="10" fill={sun} />
        <path d="M21 25h18v13H21z" fill="none" stroke="var(--warn-bd)" strokeWidth="2.4" strokeLinejoin="round" />
        <path d="M21 25l9 7 9-7" fill="none" stroke="var(--warn-bd)" strokeWidth="2.4" strokeLinejoin="round" />
        <rect x="58" y="19" width="76" height="8" rx="4" fill={deep} opacity="0.7" />
        <rect x="58" y="35" width="52" height="7" rx="3.5" fill={line} />
      </g></g>

      {/* Care (heart) and protected record (shield) */}
      <g transform="translate(96 132)"><g className="ill-float late">
        <circle cx="30" cy="30" r="30" fill="var(--ill-paper)" stroke={line} strokeWidth="2" />
        <path d="M30 44s-14-8.5-14-18a8 8 0 0 1 14-5 8 8 0 0 1 14 5c0 9.5-14 18-14 18z" fill={apricot} />
      </g></g>
      <g transform="translate(398 128)"><g className="ill-float late">
        <circle cx="26" cy="26" r="26" fill="var(--ill-paper)" stroke={line} strokeWidth="2" />
        <path d="M26 12l12 5v9c0 8-5.5 13-12 15-6.5-2-12-7-12-15v-9z" fill={mint} stroke={deep} strokeWidth="2.4" strokeLinejoin="round" />
        <path d="M21 26l4 4 7-8" fill="none" stroke={deep} strokeWidth="2.4" strokeLinecap="round" strokeLinejoin="round" />
      </g></g>
    </svg>
  );
}
