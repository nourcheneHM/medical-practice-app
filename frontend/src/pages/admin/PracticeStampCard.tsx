import { t } from "../../i18n";
import { useCallback, useEffect, useRef, useState } from "react";
import { ImagePlus, Stamp, Trash2 } from "lucide-react";
import { stampApi } from "../../services/api/account";
import { fetchFile } from "../../services/download";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useToast } from "../../contexts/ToastContext";
import { ConfirmDialog, KeyValue, Loading } from "../../components/ui";
import type { PracticeStamp } from "../../types/domain";
import { fmtBytes, fmtDateTime } from "../../utils/format";

/** Same limits as the backend (StampImageValidator); checked here first so a wrong file is not even sent. */
export const STAMP_MAX_BYTES = 512 * 1024;
const ACCEPTED = ["image/png", "image/jpeg"];

/** Client-side first check of a chosen file; the backend checks the real content again. */
export function stampFileProblem(file: File): string | null {
  const byName = /\.(png|jpe?g)$/i.test(file.name);
  if (!ACCEPTED.includes(file.type) && !byName) return t("Choisissez une image PNG ou JPEG.");
  if (file.size > STAMP_MAX_BYTES) return t("L'image dépasse 512 Ko.");
  if (file.size === 0) return t("Le fichier est vide.");
  return null;
}

/**
 * « Cachet du cabinet » (OBS-30, ADMIN only): preview of the active stamp, upload / replace, retire. The image is
 * fetched with the token, like the other files (OBS-21), and shown from a temporary object URL.
 */
export function PracticeStampCard() {
  const toast = useToast();
  const [stamp, setStamp] = useState<PracticeStamp | null | undefined>(undefined);
  const [imageUrl, setImageUrl] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [previewFailed, setPreviewFailed] = useState(false);
  const [busy, setBusy] = useState(false);
  const [retiring, setRetiring] = useState(false);
  const input = useRef<HTMLInputElement>(null);
  const urlRef = useRef<string | null>(null);

  const showImage = (url: string | null) => {
    if (urlRef.current) URL.revokeObjectURL(urlRef.current);
    urlRef.current = url;
    setImageUrl(url);
  };

  // The details decide what is shown: « no stamp » only on STAMP_NOT_SET; any other failure leaves the state unknown
  // (error + retry, no upload). A failed preview never hides an active stamp or its actions.
  const load = useCallback(async () => {
    setLoadError(null);
    setPreviewFailed(false);
    let current: PracticeStamp;
    try {
      current = await stampApi.get();
    } catch (e) {
      showImage(null);
      if (e instanceof ApiError && e.code === "STAMP_NOT_SET") {
        setStamp(null);
      } else {
        setStamp(undefined);
        setLoadError(messageFor(e));
      }
      return;
    }
    setStamp(current);
    try {
      const file = await fetchFile("/settings/stamp/image", undefined, "cachet.png");
      showImage(URL.createObjectURL(new Blob([file.blob], { type: "image/png" })));
    } catch {
      showImage(null);
      setPreviewFailed(true);
    }
  }, []);

  useEffect(() => {
    load();
    return () => { if (urlRef.current) URL.revokeObjectURL(urlRef.current); };
  }, [load]);

  async function choose(e: React.ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0];
    e.target.value = "";
    if (!file) return;
    const problem = stampFileProblem(file);
    setError(problem);
    if (problem) return;
    setBusy(true);
    try {
      await stampApi.upload(file);
      toast(t("Cachet enregistré. Il figurera sur les prochaines factures émises et les prochains reçus."));
      setError(null);
      await load();
    } catch (err) {
      setError(messageFor(err));
    } finally {
      setBusy(false);
    }
  }

  async function retire() {
    setBusy(true);
    try {
      await stampApi.retire();
      toast(t("Cachet retiré. Les prochains documents n'en auront pas."));
      setRetiring(false);
      await load();
    } catch (err) {
      setRetiring(false);
      setError(messageFor(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card pad form" style={{ maxWidth: 720 }} aria-labelledby="stamp-title">
      <h2 id="stamp-title" className="row" style={{ gap: 8 }}><Stamp size={18} /> {t("Cachet du cabinet")}</h2>
      <p className="small muted" style={{ margin: 0 }}>
        {t("Imprimé automatiquement sur les factures émises et les reçus de paiement, quel que soit le membre du personnel ou le patient qui les télécharge. Les documents déjà émis gardent le cachet de leur émission.")}
      </p>
      {error && <div className="alert bad" role="alert">{error}</div>}
      {loadError && (
        <div className="alert bad" role="alert" data-testid="stamp-load-error">
          <div style={{ flex: 1 }}>{t("Impossible de savoir si un cachet est enregistré :")} {loadError}</div>
          <button type="button" className="btn secondary small" onClick={() => load()}>{t("Réessayer")}</button>
        </div>
      )}
      {stamp === undefined && !loadError && <Loading label={t("Chargement du cachet…")} />}
      {stamp === null && <div className="alert info">{t("Aucun cachet : les documents sont émis sans cachet.")}</div>}
      {stamp && (
        <div className="stamp-current">
          <div className="stamp-preview">
            {imageUrl ? <img src={imageUrl} alt={t("Cachet du cabinet actuel")} />
              : previewFailed ? <span className="small muted" data-testid="stamp-preview-unavailable">{t("Aperçu indisponible")}</span>
                : <span className="spinner" />}
          </div>
          <KeyValue items={[
            [t("Dimensions"), `${stamp.widthPx} × ${stamp.heightPx} px`],
            [t("Taille"), fmtBytes(stamp.sizeBytes)],
            [t("Ajouté le"), fmtDateTime(stamp.uploadedAt)],
            [t("Par"), stamp.uploadedByName],
          ]} />
        </div>
      )}
      <div className="row">
        <input ref={input} type="file" accept="image/png,image/jpeg" className="sr-only" onChange={choose} data-testid="stamp-file" tabIndex={-1} aria-hidden="true" />
        <button type="button" className="btn" onClick={() => input.current?.click()} disabled={busy || stamp === undefined}>
          {busy ? <span className="spinner" /> : <ImagePlus size={16} />} {stamp ? t("Remplacer le cachet") : t("Ajouter un cachet")}
        </button>
        {stamp && <button type="button" className="btn secondary" onClick={() => setRetiring(true)} disabled={busy}><Trash2 size={15} /> {t("Retirer le cachet")}</button>}
      </div>
      <p className="small muted" style={{ margin: 0 }}>
        {t("PNG (fond transparent conseillé) ou JPEG, 512 Ko au plus, de 50 à 2000 pixels de côté. L'image est convertie en PNG et ses métadonnées sont retirées. Ce cachet est une image : ce n'est pas une signature électronique.")}
      </p>
      {retiring && (
        <ConfirmDialog title={t("Retirer le cachet ?")} danger busy={busy} confirmLabel={t("Retirer le cachet")} cancelLabel={t("Annuler")} onCancel={() => setRetiring(false)} onConfirm={retire}
          message={t("Les factures et reçus déjà émis gardent leur cachet ; les prochains n'en auront pas. L'image reste archivée et n'est jamais supprimée.")} />
      )}
    </section>
  );
}
