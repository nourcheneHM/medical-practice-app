/** Small accessible SVG bar chart (no chart library): the highest bar is highlighted, an optional dashed line marks a reference. */
export interface ChartSpec {
  title: string;
  labels: string[];
  values: number[];
  /** Shown on top of the bars, e.g. "12,5 %". */
  display: (v: number) => string;
  reference?: { value: number; label: string };
}

export function BarChart({ spec, height = 140 }: { spec: ChartSpec; height?: number }) {
  const max = Math.max(...spec.values, spec.reference?.value ?? 0, 1e-9);
  const w = 360;
  const top = 18;
  const bottom = 22;
  const plotH = height - top - bottom;
  const slot = w / Math.max(spec.values.length, 1);
  const barW = Math.min(36, slot * 0.62);
  const y = (v: number) => top + plotH - (v / max) * plotH;
  const maxIndex = spec.values.indexOf(Math.max(...spec.values));
  const small = spec.values.length > 8;

  return (
    <div className="chart-box">
      <div className="t">{spec.title}{spec.reference ? ` · ${spec.reference.label}` : ""}</div>
      <svg width="100%" viewBox={`0 0 ${w} ${height}`} role="img" aria-label={`${spec.title}: ${spec.labels.map((l, i) => `${l} ${spec.display(spec.values[i])}`).join(", ")}`}>
        <line x1="0" y1={top + plotH} x2={w} y2={top + plotH} stroke="var(--bd)" />
        {spec.values.map((v, i) => {
          const x = i * slot + (slot - barW) / 2;
          const hi = i === maxIndex && v > 0;
          const h = Math.max(1, top + plotH - y(v));
          const inside = h > 18 && !small;
          return (
            <g key={`${spec.labels[i]}-${i}`} fontFamily="inherit" fontSize={small ? 9 : 10.5} textAnchor="middle">
              <rect x={x} y={y(v)} width={barW} height={h} rx="4" fill={hi ? "var(--p)" : "var(--arctic)"} />
              <text x={x + barW / 2} y={inside ? y(v) + 13 : y(v) - 4} fill={hi && inside ? "var(--on-fill)" : "var(--p-dark)"} fontWeight="600">{spec.display(v)}</text>
              <text x={x + barW / 2} y={height - 6} fill="var(--mut)">{spec.labels[i]}</text>
            </g>
          );
        })}
        {spec.reference && <line x1="0" y1={y(spec.reference.value)} x2={w} y2={y(spec.reference.value)} stroke="var(--mut)" strokeDasharray="3 3" opacity=".7" />}
      </svg>
    </div>
  );
}
