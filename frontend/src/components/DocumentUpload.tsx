import { useState } from "react";
import { Upload } from "lucide-react";
import { ALLOWED_DOCUMENT_TYPES, MAX_DOCUMENT_BYTES } from "../services/api/medical";
import { messageFor } from "../services/errors";
import { DOCUMENT_CATEGORY } from "../i18n/labels";
import type { DocumentCategory } from "../types/domain";
import { Field } from "./ui";
import { t } from "../i18n";

/** Multipart upload (file, category, title ≤ 200). PDF, JPEG or PNG only, ≤ 10 MB: checked here first, the backend checks the content again. */
export function DocumentUpload({ onUpload, onDone }: { onUpload: (file: File, category: DocumentCategory, title: string) => Promise<unknown>; onDone: () => void }) {
  const [file, setFile] = useState<File | null>(null);
  const [category, setCategory] = useState<DocumentCategory>("LAB_RESULT");
  const [title, setTitle] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  function pick(f: File | null) {
    setError(null);
    if (f && f.size > MAX_DOCUMENT_BYTES) {
      setError(t("Le fichier dépasse 10 Mo."));
      return setFile(null);
    }
    if (f && f.type && !ALLOWED_DOCUMENT_TYPES.includes(f.type)) {
      setError(t("Seuls les fichiers PDF, JPEG ou PNG sont acceptés."));
      return setFile(null);
    }
    setFile(f);
    if (f && !title) setTitle(f.name.replace(/\.[^.]+$/, "").slice(0, 200));
  }

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    if (!file || !title.trim()) return;
    setBusy(true);
    setError(null);
    try {
      await onUpload(file, category, title.trim());
      setFile(null);
      setTitle("");
      (e.target as HTMLFormElement).reset();
      onDone();
    } catch (err) {
      setError(messageFor(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="upload-form" onSubmit={submit}>
      {error && <div className="alert bad" role="alert" style={{ gridColumn: "1 / -1" }}>{error}</div>}
      <Field label={t("Fichier (PDF, JPEG, PNG, 10 Mo max.)")}><input type="file" accept=".pdf,.jpg,.jpeg,.png,application/pdf,image/jpeg,image/png" onChange={(e) => pick(e.target.files?.[0] ?? null)} /></Field>
      <Field label={t("Catégorie")}>
        <select value={category} onChange={(e) => setCategory(e.target.value as DocumentCategory)}>
          {Object.entries(DOCUMENT_CATEGORY).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
        </select>
      </Field>
      <Field label={t("Titre")}><input value={title} maxLength={200} onChange={(e) => setTitle(e.target.value)} /></Field>
      <button className="btn" disabled={busy || !file || !title.trim()}>{busy ? <span className="spinner" /> : <Upload size={15} />} {t("Ajouter")}</button>
    </form>
  );
}
