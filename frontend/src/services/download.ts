import { send, type Query } from "./http";

/**
 * Downloads a file of the API (PDF, receipt, document, CSV) with the Authorization header, never with the token in a URL
 * and never with window.open: fetch → blob → temporary object URL → click → revoke.
 */
export async function download(path: string, query?: Query, fallbackName = "document"): Promise<void> {
  const res = await send(path, { query, headers: { Accept: "*/*" } });
  const blob = await res.blob();
  const name = fileNameFrom(res.headers.get("Content-Disposition")) ?? fallbackName;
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
