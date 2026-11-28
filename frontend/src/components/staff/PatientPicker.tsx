import { useState } from "react";
import { Search } from "lucide-react";
import { doctorsApi, patientsApi } from "../../services/api/people";
import { useAsync } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import type { PatientBase } from "../../types/domain";
import { fmtLocalDate } from "../../utils/format";
import { t } from "../../i18n";

/** Patient search by role: secretary → GET /patients (active files); doctor → GET /doctors/me/patients (authorized only). */
export function PatientPicker({ onPick }: { onPick: (p: PatientBase) => void }) {
  const { user } = useAuth();
  const [q, setQ] = useState("");
  const term = q.trim();
  const found = useAsync(
    () => (term.length < 2 ? Promise.resolve(null) : user?.role === "DOCTOR" ? doctorsApi.myPatients({ q: term, size: 8 }) : patientsApi.list({ q: term, size: 8 })),
    [term, user?.role],
  );
  return (
    <div className="form">
      <label className="field">{t("Patient")}
        <div className="input-icon"><Search size={15} /><input value={q} onChange={(e) => setQ(e.target.value)} placeholder={t("Nom, prénom ou n° de dossier (2 caractères min.)")} autoFocus /></div>
      </label>
      {found.loading && term.length >= 2 && <span className="small muted">{t("Recherche…")}</span>}
      {found.data && (found.data.content.length ? (
        <div className="pick-list">
          {found.data.content.map((p) => (
            <button type="button" key={p.id} onClick={() => onPick(p)}>
              <b>{p.lastName.toUpperCase()} {p.firstName}</b><span className="small muted">{p.fileNumber} {t("· né(e) le")} {fmtLocalDate(p.birthDate)}</span>
            </button>
          ))}
        </div>
      ) : <span className="small muted">{t("Aucun patient trouvé")}{user?.role === "DOCTOR" ? t(" parmi vos patients") : ""}.</span>)}
    </div>
  );
}
