import { useState } from "react";
import { Link, useParams } from "react-router-dom";
import { Archive, ArchiveRestore, ArrowLeft, CalendarPlus, ChevronLeft, ChevronRight, Pencil } from "lucide-react";
import { patientsApi } from "../../services/api/people";
import { appointmentsApi } from "../../services/api/scheduling";
import { invoicesApi } from "../../services/api/billing";
import { messageFor } from "../../services/errors";
import { useAsync, useDocumentTitle, usePaged } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { AppointmentChip, Avatar, ConfirmDialog, Empty, ErrorBox, InvoiceChip, KeyValue, Loading, Pager, PaymentStateChip } from "../../components/ui";
import { AppointmentModal } from "../../components/staff/AppointmentModal";
import { BookForPatient } from "../../components/staff/BookForPatient";
import { PatientForm } from "./Patients";
import { InvoiceDetailModal } from "./Invoices";
import { ConsultationsTab, DocumentsTab, HistoryTab, PrescriptionsTab } from "./MedicalTabs";
import type { Appointment, PatientSecretaryView, PatientView } from "../../types/domain";
import { addDays, age, doctorName, fmtDate, fmtDay, fmtLocalDate, fmtTime, fmtTnd, toInstantParam, todayKey } from "../../utils/format";
import { t } from "../../i18n";

type Tab = "overview" | "appointments" | "invoices" | "history" | "consultations" | "prescriptions" | "documents";

export function PatientDetail() {
  const { id = "" } = useParams();
  const { user } = useAuth();
  const isDoctor = user?.role === "DOCTOR";
  const isSecretary = user?.role === "SECRETARY";
  const patient = useAsync(() => patientsApi.get(id), [id]);
  const p = patient.data;
  useDocumentTitle(p ? `${p.lastName.toUpperCase()} ${p.firstName}` : t("Patient"));
  const [tab, setTab] = useState<Tab>("overview");

  // Menus by role (G-25): medical tabs for doctors only; invoices for the secretary only.
  const tabs: [Tab, string][] = [
    ["overview", isSecretary ? t("Coordonnées") : t("Identité")],
    ["appointments", "Rendez-vous"],
    ...(isSecretary ? ([["invoices", "Factures"]] as [Tab, string][]) : []),
    ...(isDoctor ? ([["history", "Antécédents"], ["consultations", "Consultations"], ["prescriptions", "Ordonnances"], ["documents", "Documents"]] as [Tab, string][]) : []),
  ];

  return (
    <div>
      <Link to="/app/patients" className="small"><ArrowLeft size={14} /> {t("Patients")}</Link>
      {patient.loading && !p && <Loading />}
      {patient.error && <div style={{ marginTop: 12 }}><ErrorBox error={patient.error} /></div>}
      {p && (
        <>
          <div className="page-head" style={{ marginTop: 10 }}>
            <div className="person">
              <Avatar first={p.firstName} last={p.lastName} large />
              <div>
                <h1>{p.lastName.toUpperCase()} {p.firstName}</h1>
                <div className="sub">{p.fileNumber} {t("· né(e) le")} {fmtLocalDate(p.birthDate)} {t("({n} ans)", { n: age(p.birthDate) })}{p.active === false && <> · <span className="chip c-grey">{t("Archivé")}</span></>}</div>
              </div>
            </div>
          </div>
          <div className="underline-tabs" role="tablist">
            {tabs.map(([k, v]) => <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? "on" : ""} onClick={() => setTab(k)}>{t(v)}</button>)}
          </div>
          {tab === "overview" && <Overview p={p} onChanged={patient.reload} />}
          {tab === "appointments" && <PatientAppointments p={p} />}
          {tab === "invoices" && isSecretary && <PatientInvoices patientId={p.id} />}
          {tab === "history" && isDoctor && <HistoryTab patientId={p.id} />}
          {tab === "consultations" && isDoctor && <ConsultationsTab patientId={p.id} />}
          {tab === "prescriptions" && isDoctor && <PrescriptionsTab patientId={p.id} />}
          {tab === "documents" && isDoctor && <DocumentsTab patientId={p.id} />}
        </>
      )}
    </div>
  );
}

function Overview({ p, onChanged }: { p: PatientView; onChanged: () => void }) {
  const { user } = useAuth();
  const toast = useToast();
  const isSecretary = user?.role === "SECRETARY";
  const [editing, setEditing] = useState(false);
  const [archiving, setArchiving] = useState(false);
  const [busy, setBusy] = useState(false);

  async function toggleActive() {
    setBusy(true);
    try {
      await patientsApi.setActive(p.id, !p.active);
      toast(p.active ? t("Dossier archivé.") : t("Dossier restauré."));
      onChanged();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
      setArchiving(false);
    }
  }

  if (!isSecretary) {
    return (
      <div className="card pad">
        <KeyValue items={[[t("Nom"), `${p.firstName} ${p.lastName}`], [t("N° de dossier"), p.fileNumber], [t("Date de naissance"), fmtLocalDate(p.birthDate)]]} />
        <p className="small muted" style={{ marginTop: 12, marginBottom: 0 }}>{t("Les coordonnées sont gérées par le secrétariat.")}</p>
      </div>
    );
  }
  const s = p as PatientSecretaryView;
  return (
    <div className="grid cols-2" style={{ alignItems: "start" }}>
      <div className="card">
        <div className="card-head"><h2>{t("Coordonnées")}</h2><div className="spacer" /><button className="btn secondary small" onClick={() => setEditing(true)}><Pencil size={14} /> {t("Modifier")}</button></div>
        <div className="pad" style={{ paddingTop: 0 }}>
          <KeyValue items={[
            [t("Téléphone de contact"), s.phone ?? "-"],
            ["E-mail", s.email ?? "-"],
            [t("Adresse"), [s.addressLine, [s.postalCode, s.city].filter(Boolean).join(" ")].filter(Boolean).join(", ") || "-"],
            [t("Compte en ligne"), s.linked ? t("Oui") : t("Non")],
            [t("Créé le"), s.createdAt ? fmtDate(s.createdAt) : "-"],
            [t("Modifié le"), s.updatedAt ? fmtDate(s.updatedAt) : "-"],
          ]} />
        </div>
      </div>
      <div className="card pad form">
        <h2>{t("Archivage")}</h2>
        <p className="muted small" style={{ margin: 0 }}>{t("Un dossier n'est jamais supprimé. Archivé, il n'apparaît plus dans les recherches et n'est plus accessible aux médecins.")}</p>
        <button className="btn secondary" style={{ alignSelf: "flex-start" }} onClick={() => setArchiving(true)}>{s.active ? <><Archive size={15} /> {t("Archiver")}</> : <><ArchiveRestore size={15} /> {t("Restaurer")}</>}</button>
      </div>
      {editing && <PatientForm patient={s} onClose={() => setEditing(false)} onSaved={() => { setEditing(false); onChanged(); }} />}
      {archiving && <ConfirmDialog title={s.active ? t("Archiver ce dossier ?") : t("Restaurer ce dossier ?")} busy={busy} confirmLabel={s.active ? t("Archiver") : t("Restaurer")} onCancel={() => setArchiving(false)} onConfirm={toggleActive}
        message={s.active ? t("Le dossier restera consultable dans « Archivés » et pourra être restauré.") : t("Le dossier redeviendra actif.")} />}
    </div>
  );
}

/** Appointments of the patient by 62-day windows (the backend limit), not 2000–2100. */
function PatientAppointments({ p }: { p: PatientView }) {
  const [start, setStart] = useState(addDays(todayKey(), -31));
  const end = addDays(start, 62);
  const list = useAsync(() => appointmentsApi.list({ patientId: p.id, from: toInstantParam(start), to: toInstantParam(end) }), [p.id, start]);
  const [open, setOpen] = useState<Appointment | null>(null);
  const [booking, setBooking] = useState(false);
  const items = [...(list.data ?? [])].sort((a, b) => b.start.localeCompare(a.start));
  return (
    <div className="card">
      <div className="card-head">
        <button className="iconbtn" onClick={() => setStart(addDays(start, -62))} aria-label={t("Période précédente")}><ChevronLeft size={16} /></button>
        <b className="small">{fmtLocalDate(start)} – {fmtLocalDate(addDays(end, -1))}</b>
        <button className="iconbtn" onClick={() => setStart(addDays(start, 62))} aria-label={t("Période suivante")}><ChevronRight size={16} /></button>
        <div className="spacer" />
        {p.active !== false && <button className="btn small" onClick={() => setBooking(true)}><CalendarPlus size={14} /> {t("Nouveau rendez-vous")}</button>}
      </div>
      {list.loading && <Loading />}
      {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
      {list.data && (items.length ? (
        <div className="table-wrap">
          <table className="table">
            <thead><tr><th>{t("Date")}</th><th>{t("Heure")}</th><th>{t("Médecin")}</th><th>{t("Statut")}</th></tr></thead>
            <tbody>
              {items.map((a) => (
                <tr key={a.id} className="clickable" onClick={() => setOpen(a)}>
                  <td>{fmtDay(a.start)}</td><td className="num">{fmtTime(a.start)}</td><td>{doctorName(a.doctor)}</td><td><AppointmentChip status={a.status} /></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : <Empty text={t("Aucun rendez-vous sur cette période.")} />)}
      {open && <AppointmentModal a={open} onClose={() => setOpen(null)} onChanged={list.reload} />}
      {booking && <BookForPatient patient={p} onClose={() => setBooking(false)} onBooked={() => { setBooking(false); list.reload(); }} />}
    </div>
  );
}

function PatientInvoices({ patientId }: { patientId: string }) {
  const list = usePaged((page) => invoicesApi.list({ patientId, page, size: 20 }), [patientId]);
  const [open, setOpen] = useState<string | null>(null);
  return (
    <div className="card">
      {list.loading && !list.data && <Loading />}
      {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
      {list.data && (list.data.content.length ? (
        <div className="table-wrap">
          <table className="table">
            <thead><tr><th>{t("Numéro")}</th><th>{t("Soins du")}</th><th className="num">{t("Total")}</th><th className="num">{t("Solde")}</th><th>{t("État")}</th></tr></thead>
            <tbody>
              {list.data.content.map((i) => (
                <tr key={i.id} className="clickable" onClick={() => setOpen(i.id)}>
                  <td className="strong num">{i.number ?? <span className="muted">{t("Brouillon")}</span>}</td><td>{fmtLocalDate(i.serviceDate)}</td>
                  <td className="num">{fmtTnd(i.total)}</td><td className="num">{fmtTnd(i.balance)}</td>
                  <td>{i.status === "ISSUED" ? <PaymentStateChip state={i.paymentState} /> : <InvoiceChip status={i.status} />}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : <Empty text={t("Aucune facture. Une facture se crée depuis un rendez-vous terminé.")} />)}
      {list.data && <Pager {...list.data} onPage={list.setPage} />}
      {open && <InvoiceDetailModal id={open} onClose={() => setOpen(null)} onChanged={list.reload} />}
    </div>
  );
}
