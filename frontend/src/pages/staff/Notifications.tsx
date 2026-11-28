import { useState } from "react";
import { useLocation } from "react-router-dom";
import { RotateCw } from "lucide-react";
import { notificationsApi } from "../../services/api/billing";
import { messageFor } from "../../services/errors";
import { useDocumentTitle, usePaged } from "../../hooks/useAsync";
import { useToast } from "../../contexts/ToastContext";
import { Empty, ErrorBox, Loading, NotificationChip, PageHeader, Pager } from "../../components/ui";
import { NOTIFICATION_STATUS, NOTIFICATION_TYPE, SKIP_REASON } from "../../i18n/labels";
import type { NotificationStatus } from "../../types/domain";
import { fmtDateTime, fullName } from "../../utils/format";
import { t } from "../../i18n";

const FILTERS: (NotificationStatus | "")[] = ["", "FAILED", "PENDING", "SENT", "SKIPPED", "CANCELLED"];

/** Secretary only. Addresses are never returned: to fix one, edit the patient file, then "Renvoyer". */
export function Notifications() {
  useDocumentTitle(t("Suivi des e-mails"));
  const toast = useToast();
  const location = useLocation();
  const [status, setStatus] = useState<NotificationStatus | "">((location.state as { status?: NotificationStatus } | null)?.status ?? "");
  const list = usePaged((page) => notificationsApi.list({ status: status || undefined, page, size: 20 }), [status]);
  const [busy, setBusy] = useState<string | null>(null);

  async function resend(id: string) {
    setBusy(id);
    try {
      await notificationsApi.resend(id);
      toast(t("E-mail renvoyé : il part dans quelques secondes."));
      list.reload();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(null);
    }
  }

  return (
    <div>
      <PageHeader title={t("Suivi des e-mails")} sub={t("E-mails envoyés aux patients (confirmation, annulation, déplacement, rappel 24 h avant). Trois tentatives automatiques avant l'échec.")} />
      <div className="card">
        <div className="card-head">
          <div className="tabs" style={{ flexWrap: "wrap" }}>
            {FILTERS.map((s) => <button key={s} className={status === s ? "on" : ""} onClick={() => setStatus(s)}>{s ? NOTIFICATION_STATUS[s] : t("Tous")}</button>)}
          </div>
        </div>
        {list.loading && !list.data && <Loading />}
        {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
        {list.data && (list.data.content.length ? (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>{t("Rendez-vous")}</th><th>{t("Patient")}</th><th>{t("E-mail")}</th><th>{t("État")}</th><th>{t("Tentatives")}</th><th>{t("Envoyé")}</th><th /></tr></thead>
              <tbody>
                {list.data.content.map((n) => (
                  <tr key={n.id}>
                    <td className="num">{fmtDateTime(n.startAt)}</td>
                    <td>{fullName(n.patient)}<div className="small muted">{n.patient.fileNumber}</div></td>
                    <td>{NOTIFICATION_TYPE[n.type]}{n.resendOf && <div className="small muted">{t("renvoi")}</div>}</td>
                    <td><NotificationChip status={n.status} />{n.skipReason && <div className="small muted">{SKIP_REASON[n.skipReason]}</div>}{n.status === "FAILED" && n.lastErrorType && <div className="small muted" title={t("Pour le support")}>{n.lastErrorType}</div>}</td>
                    <td className="num">{n.attempts}/3</td>
                    <td className="num">{n.sentAt ? fmtDateTime(n.sentAt) : "-"}</td>
                    <td style={{ textAlign: "right" }}>{n.status === "FAILED" && <button className="btn secondary small" disabled={busy === n.id} onClick={() => resend(n.id)}><RotateCw size={14} /> {t("Renvoyer")}</button>}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : <Empty text={t("Aucun e-mail pour ce filtre.")} />)}
        {list.data && <Pager {...list.data} onPage={list.setPage} />}
      </div>
      <p className="small muted" style={{ marginTop: 10 }}>{t("Les e-mails ne contiennent ni information médicale ni lien. Une adresse erronée se corrige dans le dossier du patient, puis « Renvoyer ».")}</p>
    </div>
  );
}
