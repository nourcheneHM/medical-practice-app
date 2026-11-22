import { FlaskConical } from "lucide-react";
import { isMock } from "../config";
import { resetDb } from "../services/mock/db";

/** Visible reminder that mock mode shows synthetic data, with a reset button. */
export function DemoBanner() {
  if (!isMock) return null;
  return (
    <div className="mock-banner" role="note">
      <FlaskConical size={14} />
      <span><b>Demo mode</b>: synthetic data stored in this browser, same access rules as the backend. The help assistant uses the real backend.</span>
      <button className="link-btn small" onClick={() => { resetDb(); window.location.reload(); }}>Reset demo data</button>
    </div>
  );
}
