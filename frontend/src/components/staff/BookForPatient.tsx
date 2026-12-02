import { useState } from "react";
import { doctorsApi } from "../../services/api/people";
import { appointmentsApi } from "../../services/api/scheduling";
import { messageFor } from "../../services/errors";
import { useAsync } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { Modal } from "../ui";
import { SlotPicker } from "../SlotPicker";
import { PatientPicker } from "./PatientPicker";
import type { PatientBase, Slot } from "../../types/domain";
import { doctorName, fmtDay, fmtTime, fullName } from "../../utils/format";
import { t } from "../../i18n";

/**
 * Staff booking (G-17): secretary {doctorId, patientId, startAt}; doctor {patientId, startAt} (doctorId omitted).
 * The slot is chosen from the doctor's free slots; SLOT_CONFLICT reloads them.
 */
export function BookForPatient({ patient: preset, doctorId: presetDoctor, onClose, onBooked }: { patient?: PatientBase; doctorId?: string; onClose: () => void; onBooked: () => void }) {
  const { user } = useAuth();
  const toast = useToast();
  const isDoctor = user?.role === "DOCTOR";
  const doctors = useAsync(() => (isDoctor ? Promise.resolve([]) : doctorsApi.list()), [isDoctor]);
  const [patient, setPatient] = useState<PatientBase | null>(preset ?? null);
  const [doctorId, setDoctorId] = useState(presetDoctor ?? "");
  const [slot, setSlot] = useState<Slot | null>(null);
  const [busy, setBusy] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);
  const doctor = isDoctor ? "me" : doctorId || doctors.data?.[0]?.id || "";

  async function book() {
    if (!patient || !slot) return;
    setBusy(true);
    try {
      await appointmentsApi.book(isDoctor ? { patientId: patient.id, startAt: slot.start } : { doctorId: doctor, patientId: patient.id, startAt: slot.start });
      toast(t("Rendez-vous réservé. Le patient reçoit une confirmation par e-mail."));
      onBooked();
    } catch (e) {
      toast(messageFor(e), true);
      setSlot(null);
      setReloadKey((k) => k + 1);
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal title={t("Nouveau rendez-vous")} wide onClose={onClose} footer={
      <><span className="small muted" style={{ marginRight: "auto" }}>{slot ? t("{day} à {time}", { day: fmtDay(slot.start), time: fmtTime(slot.start) }) : t("Choisissez un patient et un créneau.")}</span>
        <button className="btn secondary" onClick={onClose}>{t("Annuler")}</button>
        <button className="btn" disabled={!patient || !slot || busy} onClick={book}>{busy && <span className="spinner" />}{t("Réserver")}</button></>
    }>
      <div className="form">
        {patient ? (
          <div className="row"><b>{fullName(patient)}</b><span className="small muted">{patient.fileNumber}</span>{!preset && <button className="btn ghost small" onClick={() => setPatient(null)}>{t("Changer")}</button>}</div>
        ) : <PatientPicker onPick={setPatient} />}
        {!isDoctor && (
          <label className="field">{t("Médecin")}
            <select value={doctor} onChange={(e) => { setDoctorId(e.target.value); setSlot(null); }}>
              {(doctors.data ?? []).map((d) => <option key={d.id} value={d.id}>{doctorName(d)}{d.specialty ? ` · ${d.specialty}` : ""}</option>)}
            </select>
          </label>
        )}
        {patient && doctor && <div className="card"><SlotPicker doctor={doctor} picked={slot?.start} onPick={setSlot} reloadKey={reloadKey} /></div>}
      </div>
    </Modal>
  );
}
