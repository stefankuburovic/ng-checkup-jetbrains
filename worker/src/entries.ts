import type { Finding, Report, Severity } from 'ng-checkup-cli';

/**
 * Where each check is documented; every annotation links to its check's
 * section, whose anchor is the check id, as in the SARIF renderer.
 */
export const DOCS_URL = 'https://github.com/stefankuburovic/ng-checkup/blob/main/docs/checks.md';

/**
 * The file a finding about the project as a whole is attached to (an outdated
 * Angular, a package that blocks the upgrade). Same rule as ng-checkup's SARIF
 * renderer and the VS Code extension.
 */
export const PROJECT_FILE = 'package.json';

/**
 * How an entry shows in the editor, in the IDE's words: `warning` is a
 * yellow underline, `weak` a faint one, `info` only a gutter tooltip.
 * `high` findings are warnings, not errors: they are modernisation debts in
 * code that builds, as in the VS Code extension.
 */
export type EntryLevel = 'warning' | 'weak' | 'info';

/** One annotation to show, decided here so the Kotlin side only places it. */
export interface Entry {
  /** Relative to the analysed root, with forward slashes, exactly as the report has it. */
  path: string;
  /** Zero-based. A finding about a whole file is on line 0. */
  line: number;
  level: EntryLevel;
  /** One line: the finding, then its area in parentheses. */
  message: string;
  /** Why it matters and what fixing it takes, plus the count of unlisted locations. */
  detail?: string;
  checkId: string;
  docsUrl: string;
}

function levelOf(severity: Severity): EntryLevel {
  switch (severity) {
    case 'high':
    case 'medium':
      return 'warning';
    case 'low':
      return 'weak';
    default:
      return 'info';
  }
}

/**
 * Every finding of a report as editor annotations: one per listed location,
 * or one on `package.json` for a finding with no file. The same finding twice
 * on one line is shown once.
 */
export function toEntries(report: Pick<Report, 'checks'>): Entry[] {
  const entries: Entry[] = [];
  const seen = new Set<string>();
  for (const check of report.checks) {
    for (const finding of check.findings) {
      const message = `${finding.message} (${check.title})`;
      const detail = detailOf(finding);
      const level = levelOf(finding.severity);
      const files = finding.files && finding.files.length > 0 ? finding.files : [{ path: PROJECT_FILE }];
      for (const file of files) {
        const line = file.line !== undefined && file.line > 0 ? file.line - 1 : 0;
        const key = `${file.path}\u0000${line}\u0000${check.id}\u0000${message}`;
        if (seen.has(key)) continue;
        seen.add(key);
        entries.push({ path: file.path, line, level, message, ...(detail ? { detail } : {}), checkId: check.id, docsUrl: `${DOCS_URL}#${check.id}` });
      }
    }
  }
  return entries;
}

/** ng-checkup's detail, and how many locations the report left out when it still capped the finding. */
function detailOf(finding: Finding): string | undefined {
  const listed = finding.files?.length ?? 0;
  const more = finding.count !== undefined && listed > 0 ? finding.count - listed : 0;
  const parts = [finding.detail, more > 0 ? `${more} more location${more === 1 ? '' : 's'} not listed.` : undefined];
  const text = parts.filter((part): part is string => Boolean(part)).join('\n\n');
  return text || undefined;
}
