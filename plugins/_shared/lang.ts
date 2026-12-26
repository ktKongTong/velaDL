export const LANGUAGE_LABELS: Record<string, string> = {
  CHS: "简",
  CHT: "繁",
  JPN: "日",
  ENG: "英",
};

export function formatLangLabels(csv: unknown): string {
  const raw = csv === undefined || csv === null ? "" : String(csv);
  const out: string[] = [];
  const tokens = raw.split(",");
  for (let i = 0; i < tokens.length; i++) {
    const code = tokens[i].trim();
    if (code === "") continue;
    out.push(Object.prototype.hasOwnProperty.call(LANGUAGE_LABELS, code) ? LANGUAGE_LABELS[code] : code);
  }
  return out.join(" ");
}
