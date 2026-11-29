import { send, type Query } from "./http";

export interface FetchedFile {
  blob: Blob;
  name: string;
  /** Media type announced by the server (without parameters), lower case; "" when absent. */
  type: string;
}

/** Fetches a file of the API with the Authorization header, never with the token in a URL. */
export async function fetchFile(path: string, query?: Query, fallbackName = "document"): Promise<FetchedFile> {
  const res = await send(path, { query, headers: { Accept: "*/*" } });
  const blob = await res.blob();
  const name = fileNameFrom(res.headers.get("Content-Disposition")) ?? fallbackName;
  const type = (res.headers.get("Content-Type") ?? blob.type ?? "").split(";")[0].trim().toLowerCase();
  return { blob, name, type };
}

/** Saves a blob already in memory: temporary object URL → click → revoke. Never window.open. */
export function saveBlob(blob: Blob, name: string): void {
  const url = URL.createObjectURL(blob);
  try {
    const a = document.createElement("a");
    a.href = url;
    a.download = name;
    a.rel = "noopener";
    document.body.appendChild(a);
    a.click();
    a.remove();
  } finally {
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }
}

/**
 * Downloads a file of the API (PDF, receipt, document, CSV) with the Authorization header, never with the token in a URL
 * and never with window.open: fetch → blob → temporary object URL → click → revoke.
 */
export async function download(path: string, query?: Query, fallbackName = "document"): Promise<void> {
  const { blob, name } = await fetchFile(path, query, fallbackName);
  saveBlob(blob, name);
}

/** File name from `Content-Disposition: attachment; filename="…"; filename*=UTF-8''…` (the RFC 5987 form wins). */
export function fileNameFrom(header: string | null): string | undefined {
  if (!header) return undefined;
  const star = /filename\*\s*=\s*([^']*)''([^;]+)/i.exec(header);
  if (star) {
    try {
      return decodeURIComponent(star[2].trim().replace(/^"|"$/g, ""));
    } catch {
      /* fall through to the plain form */
    }
  }
  const plain = /filename\s*=\s*"?([^";]+)"?/i.exec(header);
  return plain ? plain[1].trim() : undefined;
}

export type PreviewKind = "pdf" | "png" | "jpeg";

/**
 * What the browser may display inline (OBS-21, OBS-23, OBS-24): only PDF, PNG and JPEG, the types the backend accepts
 * for documents and produces for invoices and receipts. Both the announced type and the file's first bytes must agree,
 * so a mislabelled file (HTML, SVG, script…) is never rendered, only offered for download.
 */
export async function previewKind(file: FetchedFile): Promise<PreviewKind | null> {
  const head = new Uint8Array(await file.blob.slice(0, 8).arrayBuffer());
  const starts = (...bytes: number[]) => bytes.every((b, i) => head[i] === b);
  if (file.type === "application/pdf" && starts(0x25, 0x50, 0x44, 0x46, 0x2d)) return "pdf"; // %PDF-
  if (file.type === "image/png" && starts(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)) return "png";
  if (file.type === "image/jpeg" && starts(0xff, 0xd8, 0xff)) return "jpeg";
  return null;
}
