import { t } from "../i18n";
import { useEffect, useRef, useState } from "react";
import { Download, FileQuestion, Printer } from "lucide-react";
import { fetchFile, previewKind, saveBlob, type FetchedFile, type PreviewKind } from "../services/download";
import { messageFor } from "../services/errors";
import { Loading, Modal } from "./ui";

interface Shown {
  file: FetchedFile;
  kind: PreviewKind | null;
  url: string | null;
}

/**
 * In-app preview of a document, an invoice PDF or a receipt (OBS-21, OBS-23, OBS-24). The file is fetched once with the
 * token, exactly like a download (so a medical document preview is audited like a download), and kept in memory:
 * « Télécharger » saves that same copy without a second request. Only a verified PDF, PNG or JPEG is displayed; any
 * other file is offered for download only. The object URL is revoked when the preview closes. A PDF can also be
 * printed from here (« Imprimer »: the browser print dialog of the displayed PDF; if the browser refuses, the PDF opens
 * in a new tab, where it can be printed).
 */
export function FilePreview({ path, fallbackName, title, onClose }: { path: string; fallbackName: string; title: string; onClose: () => void }) {
  const [shown, setShown] = useState<Shown | null>(null);
  const [error, setError] = useState<string | null>(null);
  const frame = useRef<HTMLIFrameElement>(null);

  function print() {
    if (!shown?.url) return;
    try {
      const win = frame.current?.contentWindow;
      if (!win) throw new Error("no frame");
      win.focus();
      win.print();
    } catch {
      window.open(shown.url, "_blank", "noopener");
    }
  }

  useEffect(() => {
    let cancelled = false;
    let url: string | null = null;
    (async () => {
      try {
        const file = await fetchFile(path, undefined, fallbackName);
        const kind = await previewKind(file);
        if (cancelled) return;
        if (kind) url = URL.createObjectURL(new Blob([file.blob], { type: kind === "pdf" ? "application/pdf" : `image/${kind}` }));
        setShown({ file, kind, url });
      } catch (e) {
        if (!cancelled) setError(messageFor(e));
      }
    })();
    return () => {
      cancelled = true;
      if (url) URL.revokeObjectURL(url);
    };
  }, [path, fallbackName]);

  const name = shown?.file.name ?? fallbackName;
  return (
    <Modal title={title} xl onClose={onClose} footer={
      <>
        <span className="small muted preview-name" title={name}>{name}</span>
        <button className="btn secondary" onClick={onClose}>{t("Fermer l'aperçu")}</button>
        {shown?.kind === "pdf" && shown.url && <button className="btn secondary" onClick={print}><Printer size={15} /> {t("Imprimer")}</button>}
        <button className="btn" disabled={!shown} onClick={() => shown && saveBlob(shown.file.blob, shown.file.name)}><Download size={15} /> {t("Télécharger")}</button>
      </>
    }>
      {!shown && !error && <Loading label={t("Chargement du fichier…")} />}
      {error && <div className="alert bad" role="alert">{error}</div>}
      {shown && shown.kind === "pdf" && shown.url && <iframe ref={frame} className="preview-frame" src={shown.url} title={t("Aperçu : {name}", { name })} />}
      {shown && (shown.kind === "png" || shown.kind === "jpeg") && shown.url && (
        <div className="preview-image"><img src={shown.url} alt={t("Aperçu : {name}", { name })} /></div>
      )}
      {shown && !shown.kind && (
        <div className="empty"><FileQuestion size={30} /><div>{t("Aperçu non disponible pour ce type de fichier. Vous pouvez le télécharger.")}</div></div>
      )}
    </Modal>
  );
}
