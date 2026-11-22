import type { ChartSpec } from "../services/assistant";

/** Small accessible SVG bar chart (no chart library): highlighted maximum and optional dashed reference line. */
export function BarChart({ spec, height = 130 }: { spec: ChartSpec; height?: number }) {
  const max = Math.max(...spec.values, spec.reference?.value ?? 0, 1);
  const w = 340;
  const top = 18;
  const bottom = 22;
  const plotH = height - top - bottom;
  const slot = w / Math.max(spec.values.length, 1);
  const barW = Math.min(36, slot * 0.62);
  const y = (v: number) => top + plotH - (v / max) * plotH;
  const maxIndex = spec.values.indexOf(Math.max(...spec.values));
  const fmt = (v: number) => (spec.unit === "TND" && v >= 1000 ? `${(v / 1000).toFixed(1)}k` : String(v));

  return (
    <div className="chart-box">
      <div className="t">{spec.title}{spec.reference ? ` · dashed line = ${spec.reference.label}` : ""}</div>
      <svg width="100%" viewBox={`0 0 ${w} ${height}`} role="img" aria-label={`${spec.title}: ${spec.labels.map((l, i) => `${l} ${spec.values[i]}${spec.unit === "%" ? "%" : ""}`).join(", ")}`}>
        <line x1="0" y1={top + plotH} x2={w} y2={top + plotH} stroke="#E2E8EE" />
        {spec.values.map((v, i) => {
          const x = i * slot + (slot - barW) / 2;
          const hi = spec.highlightMax && i === maxIndex;
          const h = Math.max(1, top + plotH - y(v));
          const inside = h > 18;
          return (
            <g key={spec.labels[i]} fontFamily="inherit" fontSize="10.5" textAnchor="middle">
              <rect x={x} y={y(v)} width={barW} height={h} rx="4" fill={hi ? "#0E7C86" : "#9DD1D6"} />
              <text x={x + barW / 2} y={inside ? y(v) + 13 : y(v) - 4} fill={hi && inside ? "#fff" : "#0A5F67"} fontWeight="600">{fmt(v)}</text>
              <text x={x + barW / 2} y={height - 6} fill="#5D6E7E">{spec.labels[i]}</text>
            </g>
          );
        })}
        {spec.reference && <line x1="0" y1={y(spec.reference.value)} x2={w} y2={y(spec.reference.value)} stroke="#5D6E7E" strokeDasharray="3 3" opacity=".7" />}
      </svg>
    </div>
  );
}
