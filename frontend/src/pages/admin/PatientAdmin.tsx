import { useState } from "react";
import { Link2, Search, UserPlus, UsersRound } from "lucide-react";
import { adminPeopleApi, doctorsApi } from "../../services/api/people";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useAsync, useDocumentTitle, usePaged } from "../../hooks/useAsync";
import { useToast } from "../../contexts/ToastContext";
import { ConfirmDialog, Empty, ErrorBox, Field, Loading, Modal, PageHeader, Pager } from "../../components/ui";
import type { Assignment, Page, PatientAdminView, PatientAssignmentView, PatientBase, PendingLink } from "../../types/domain";
import { doctorName, fmtDate, fmtLocalDate } from "../../utils/format";
import { t } from "../../i18n";

/** Patient file number first and prominent (OBS-19); the other fields shown are unchanged. */
export const FileNumber = ({ value }: { value: string }) => <span className="file-no">{t("Dossier")} <b>{value}</b></span>;

function PatientLabel({ p }: { p: PatientBase }) {
  return (
    <span className="pick-head">
      <FileNumber value={p.fileNumber} />
      <b>{p.lastName.toUpperCase()} {p.firstName}</b>
      <span className="small muted">{t("né(e) le")} {fmtLocalDate(p.birthDate)}</span>
    </span>
  );
}

/** Patient search of an admin screen: the endpoint decides what is received (OBS-19), the picker only shows it. */
function PatientPicker<T extends PatientBase>({ search, onPick, detail }: {
  search: (q: { q: string; active: boolean; size: number }) => Promise<Page<T>>; onPick: (p: T) => void; detail?: (p: T) => string | null;
}) {
  const [q, setQ] = useState("");
  const found = useAsync(() => (q.trim().length < 2 ? Promise.resolve(null) : search({ q: q.trim(), active: true, size: 8 })), [q]);
  return (
    <div className="form">
      <label className="field">{t("Patient")}<div className="input-icon"><Search size={15} /><input value={q} onChange={(e) => setQ(e.target.value)} placeholder={t("Nom ou n° de dossier")} autoFocus /></div></label>
      {found.data && (found.data.content.length ? (
        <div className="pick-list">{found.data.content.map((p) => <button key={p.id} type="button" onClick={() => onPick(p)} data-testid="patient-pick"><PatientLabel p={p} />{detail?.(p) && <span className="small muted">{detail(p)}</span>}</button>)}</div>
      ) : <span className="small muted">{t("Aucun patient trouvé.")}</span>)}
    </div>
  );
}

/** Account linking: /admin/patients, with the masked e-mail (approved C5: it helps avoid a wrong link). */
const LinkingPatientPicker = ({ onPick }: { onPick: (p: PatientAdminView) => void }) =>
  <PatientPicker search={adminPeopleApi.patients} onPick={onPick} detail={(p) => p.maskedEmail} />;

/** Assignments (OBS-19): /assignments/patients, which sends no e-mail. */
const AssignmentPatientPicker = ({ onPick }: { onPick: (p: PatientAssignmentView) => void }) =>
  <PatientPicker search={adminPeopleApi.assignmentPatients} onPick={onPick} />;

/** G-13: doctor–patient assignments (ADMIN). */
export function Assignments() {
  useDocumentTitle(t("Attributions"));
  const toast = useToast();
  const doctors = useAsync(() => doctorsApi.list(), []);
  const [doctorId, setDoctorId] = useState("");
  const [active, setActive] = useState<"" | "true" | "false">("true");
  const list = usePaged((page) => adminPeopleApi.assignments({ doctorId: doctorId || undefined, active: active === "" ? undefined : active === "true", page, size: 20 }), [doctorId, active]);
  const [creating, setCreating] = useState(false);
  const [revoking, setRevoking] = useState<Assignment | null>(null);
  const [busy, setBusy] = useState(false);

  async function revoke() {
    if (!revoking) return;
    setBusy(true);
    try {
      await adminPeopleApi.revoke(revoking.id);
      toast(t("Attribution retirée."));
      list.reload();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
      setRevoking(null);
    }
  }

  return (
    <div>
      <PageHeader title={t("Attributions")} sub={t("Une attribution permet à un médecin d'accéder au dossier d'un patient (en plus des rendez-vous).")} actions={<button className="btn" onClick={() => setCreating(true)}><UsersRound size={16} /> {t("Attribuer un patient")}</button>} />
      <div className="card">
        <div className="card-head">
          <label className="field inline">{t("Médecin")}<select value={doctorId} onChange={(e) => setDoctorId(e.target.value)}><option value="">{t("Tous")}</option>{(doctors.data ?? []).map((d) => <option key={d.id} value={d.id}>{doctorName(d)}</option>)}</select></label>
          <label className="field inline">{t("État")}<select value={active} onChange={(e) => setActive(e.target.value as "" | "true" | "false")}><option value="true">{t("Actives")}</option><option value="false">{t("Retirées")}</option><option value="">{t("Toutes")}</option></select></label>
        </div>
        {list.loading && !list.data && <Loading />}
        {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
        {list.data && (list.data.content.length ? (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>{t("Médecin")}</th><th>{t("Patient")}</th><th>{t("Depuis")}</th><th>{t("État")}</th><th /></tr></thead>
              <tbody>
                {list.data.content.map((a) => (
                  <tr key={a.id}>
                    <td>{doctorName(a.doctor)}</td>
                    <td><div className="pick-head"><FileNumber value={a.patient.fileNumber} /><span>{a.patient.lastName.toUpperCase()} {a.patient.firstName}</span></div></td>
                    <td>{fmtDate(a.assignedAt)}</td>
                    <td>{a.active ? <span className="chip c-ok">{t("Active")}</span> : <span className="chip c-grey">{t("Retirée le")} {a.revokedAt ? fmtDate(a.revokedAt) : ""}</span>}</td>
                    <td style={{ textAlign: "right" }}>{a.active && <button className="btn ghost small" onClick={() => setRevoking(a)}>{t("Retirer")}</button>}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : <Empty text={t("Aucune attribution.")} />)}
        {list.data && <Pager {...list.data} onPage={list.setPage} />}
      </div>
      {creating && <AssignForm doctors={doctors.data ?? []} onClose={() => setCreating(false)} onDone={() => { setCreating(false); list.reload(); }} />}
      {revoking && <ConfirmDialog title={t("Retirer cette attribution ?")} busy={busy} confirmLabel={t("Retirer")} onCancel={() => setRevoking(null)} onConfirm={revoke}
        message={t("{doctor} n'aura plus accès au dossier de {patient}, sauf s'il a un rendez-vous avec ce patient.", { doctor: doctorName(revoking.doctor), patient: `${revoking.patient.firstName} ${revoking.patient.lastName}` })} />}
    </div>
  );
}

function AssignForm({ doctors, onClose, onDone }: { doctors: { id: string; firstName: string; lastName: string }[]; onClose: () => void; onDone: () => void }) {
  const toast = useToast();
  const [doctorId, setDoctorId] = useState(doctors[0]?.id ?? "");
  const [patient, setPatient] = useState<PatientAssignmentView | null>(null);
  const [busy, setBusy] = useState(false);
  async function save() {
    if (!patient) return;
    setBusy(true);
    try {
      await adminPeopleApi.assign(doctorId, patient.id);
      toast(t("Patient attribué."));
      onDone();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal title={t("Attribuer un patient à un médecin")} onClose={onClose} footer={<><button className="btn secondary" onClick={onClose}>{t("Annuler")}</button><button className="btn" onClick={save} disabled={!patient || !doctorId || busy}>{busy && <span className="spinner" />}{t("Attribuer")}</button></>}>
      <div className="form">
        <Field label={t("Médecin")}><select value={doctorId} onChange={(e) => setDoctorId(e.target.value)}>{doctors.map((d) => <option key={d.id} value={d.id}>{doctorName(d)}</option>)}</select></Field>
        {patient ? <div className="row"><PatientLabel p={patient} /><button className="btn ghost small" onClick={() => setPatient(null)}>{t("Changer")}</button></div> : <AssignmentPatientPicker onPick={setPatient} />}
      </div>
    </Modal>
  );
}

/** G-13: queue of patient accounts waiting for their file (link to a candidate, or create the profile). */
export function PatientLinks() {
  useDocumentTitle(t("Comptes à rattacher"));
  const list = usePaged((page) => adminPeopleApi.pendingLinks({ page, size: 20 }), []);
  const [open, setOpen] = useState<PendingLink | null>(null);
  return (
    <div>
      <PageHeader title={t("Comptes à rattacher")} sub={t("Comptes patients qui n'ont pas pu être rattachés automatiquement à un dossier. Tant qu'ils attendent, ces patients ne peuvent pas prendre rendez-vous.")} />
      <div className="card">
        {list.loading && !list.data && <Loading />}
        {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
        {list.data && (list.data.content.length ? (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>{t("Compte")}</th><th>{t("Naissance")}</th><th>{t("Raison")}</th><th>{t("Depuis")}</th><th>{t("Dossiers proches")}</th><th /></tr></thead>
              <tbody>
                {list.data.content.map((l) => (
                  <tr key={l.requestId}>
                    <td className="strong">{l.account.lastName.toUpperCase()} {l.account.firstName}<div className="small muted">{l.account.maskedEmail ?? ""}</div></td>
                    <td>{l.account.birthDate ? fmtLocalDate(l.account.birthDate) : "-"}</td>
                    <td>{l.reason === "AMBIGUOUS_MATCH" ? t("Plusieurs dossiers possibles") : t("Date de naissance manquante")}</td>
                    <td>{fmtDate(l.createdAt)}</td>
                    <td className="num">{l.candidates.length}</td>
                    <td style={{ textAlign: "right" }}><button className="btn secondary small" onClick={() => setOpen(l)}><Link2 size={14} /> {t("Traiter")}</button></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : <Empty text={t("Aucun compte en attente.")} />)}
        {list.data && <Pager {...list.data} onPage={list.setPage} />}
      </div>
      {open && <ResolveLink link={open} onClose={() => setOpen(null)} onDone={() => { setOpen(null); list.reload(); }} />}
    </div>
  );
}

function ResolveLink({ link, onClose, onDone }: { link: PendingLink; onClose: () => void; onDone: () => void }) {
  const toast = useToast();
  const [patient, setPatient] = useState<PatientAdminView | null>(null);
  const [duplicate, setDuplicate] = useState(false);
  const [busy, setBusy] = useState(false);
  // OBS-19: choosing a file only opens the comparison; nothing is linked before « Rattacher » is confirmed
  const [confirming, setConfirming] = useState<PatientAdminView | null>(null);
  const missingBirth = link.reason === "MISSING_BIRTH_DATE";

  async function linkTo(p: PatientAdminView) {
    setBusy(true);
    try {
      await adminPeopleApi.link(link.account.userId, p.id);
      toast(t("Compte rattaché au dossier {file}.", { file: p.fileNumber }));
      setConfirming(null);
      onDone();
    } catch (e) {
      toast(messageFor(e), true);
      setConfirming(null);
    } finally {
      setBusy(false);
    }
  }
  async function create(confirmDuplicate = false) {
    setBusy(true);
    try {
      const p = await adminPeopleApi.createProfile(link.account.userId, confirmDuplicate);
      toast(t("Dossier {file} créé et rattaché.", { file: p.fileNumber }));
      onDone();
    } catch (e) {
      if (e instanceof ApiError && e.code === "DUPLICATE_PATIENT") setDuplicate(true);
      else toast(messageFor(e), true);
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal title={t("Rattacher le compte de {name}", { name: `${link.account.firstName} ${link.account.lastName}` })} wide onClose={onClose}>
      <div className="form">
        {missingBirth && <div className="alert info">{t("Ce compte n'a pas de date de naissance : demandez au secrétariat de créer le dossier, puis rattachez-le ci-dessous.")}</div>}
        {link.candidates.length > 0 && (
          <>
            <h3>{t("Dossiers proches")}</h3>
            <div className="pick-list">
              {link.candidates.map((c) => <button key={c.id} type="button" disabled={busy || c.linked} onClick={() => setConfirming(c)} data-testid="link-candidate"><PatientLabel p={c} /><span className="small muted">{c.linked ? t("déjà rattaché à un autre compte") : c.maskedEmail ?? ""}</span></button>)}
            </div>
          </>
        )}
        <h3>{t("Autre dossier")}</h3>
        {patient ? <div className="row"><PatientLabel p={patient} /><button className="btn small" disabled={busy} onClick={() => setConfirming(patient)}>{t("Rattacher")}</button><button className="btn ghost small" onClick={() => setPatient(null)}>{t("Changer")}</button></div> : <LinkingPatientPicker onPick={setPatient} />}
        {!missingBirth && (
          <>
            <h3>{t("Aucun dossier ne correspond")}</h3>
            {duplicate ? (
              <div className="alert warn"><div>{t("Un dossier existe déjà avec les mêmes nom, prénom et date de naissance. S'agit-il bien d'une autre personne ?")}<div className="row" style={{ marginTop: 8 }}><button className="btn small" onClick={() => create(true)} disabled={busy}>{t("Oui, créer un nouveau dossier")}</button><button className="btn secondary small" onClick={() => setDuplicate(false)}>{t("Non")}</button></div></div></div>
            ) : <button className="btn secondary" style={{ alignSelf: "flex-start" }} onClick={() => create()} disabled={busy}><UserPlus size={15} /> {t("Créer un dossier à partir du compte")}</button>}
          </>
        )}
      </div>
      {confirming && (
        <ConfirmDialog title={t("Rattacher ce compte à ce dossier ?")} busy={busy} confirmLabel={t("Rattacher au dossier {file}", { file: confirming.fileNumber })} cancelLabel={t("Annuler")}
          onCancel={() => setConfirming(null)} onConfirm={() => linkTo(confirming)}
          message={<LinkComparison account={link.account} file={confirming} />} />
      )}
    </Modal>
  );
}

const comparable = (s: string) => s.trim().normalize("NFD").replace(/\p{Diacritic}/gu, "").toLocaleLowerCase("fr");

/**
 * OBS-19: the pending account and the chosen file side by side, with the data the screen already has (name, birth date,
 * masked e-mail; approved C5 keeps them because they prevent wrong links). The indicators only help the administrator:
 * the backend still decides whether the link is allowed.
 */
export function LinkComparison({ account, file }: { account: PendingLink["account"]; file: PatientAdminView }) {
  const birth = !account.birthDate ? "missing" : account.birthDate === file.birthDate ? "same" : "different";
  const names = comparable(account.firstName) === comparable(file.firstName) && comparable(account.lastName) === comparable(file.lastName);
  return (
    <div className="stack" style={{ gap: 12 }} data-testid="link-comparison">
      <div className="compare-grid">
        <div className="compare-col">
          <span className="small muted">{t("Compte en attente")}</span>
          <b>{account.lastName.toUpperCase()} {account.firstName}</b>
          <span>{t("né(e) le")} {account.birthDate ? fmtLocalDate(account.birthDate) : "-"}</span>
          <span className="small muted">{account.maskedEmail ?? "-"}</span>
        </div>
        <div className="compare-col">
          <FileNumber value={file.fileNumber} />
          <b>{file.lastName.toUpperCase()} {file.firstName}</b>
          <span>{t("né(e) le")} {fmtLocalDate(file.birthDate)}</span>
          <span className="small muted">{file.maskedEmail ?? "-"}</span>
        </div>
      </div>
      <div className="row small" style={{ gap: 14 }}>
        <span data-testid="name-match">{t("Nom et prénom :")} {names ? <span className="chip c-ok">{t("identiques")}</span> : <span className="chip c-warn">{t("différents")}</span>}</span>
        <span data-testid="birth-match">{t("Date de naissance :")} {birth === "same" ? <span className="chip c-ok">{t("identique")}</span>
          : birth === "different" ? <span className="chip c-warn">{t("différente")}</span> : <span className="chip c-grey">{t("non renseignée sur le compte")}</span>}</span>
      </div>
      <p className="small muted" style={{ margin: 0 }}>{t("Vérifiez qu'il s'agit bien de la même personne : le patient verra ensuite les rendez-vous, factures et documents de ce dossier.")}</p>
    </div>
  );
}
