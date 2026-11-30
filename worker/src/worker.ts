import { createInterface } from 'node:readline';
import { createAnalysisCache, loadConfig, overallScore, renderHtml, runCheckup, type AnalysisCache, type Report } from 'ng-checkup-cli';
import { toEntries, type Entry } from './entries.js';

/**
 * The Node side of the JetBrains plugin. The plugin starts it once per
 * project with the IDE's Node.js and talks to it in JSON lines: one request
 * per line on stdin, one answer per line on stdout, matched by `id`.
 *
 * It lives as long as the project is open and keeps one `AnalysisCache` per
 * root, so a run after a save re-parses only the files that changed. It also
 * keeps the last report per root, so "Open HTML report" renders it without
 * sending the whole report across the pipe twice.
 */

export type Request =
  | { id: number; type: 'analyse'; root: string; offline: boolean; attributeSelectors: boolean }
  | { id: number; type: 'html'; root: string }
  | { id: number; type: 'reset'; root: string };

/** What the plugin needs from one analysis: the score, the areas for the tool window, and the annotations. */
export interface AnalyseResult {
  /** `overallScore`; null when every area is `info`. */
  score: number | null;
  version: string;
  configPath: string | null;
  areas: Array<{ id: string; title: string; grade: string; summary: string }>;
  entries: Entry[];
}

export type Response = { id: number; ok: true; value: unknown } | { id: number; ok: false; message: string };

/** Enough for every location of a finding on a large codebase; the report caps the rest and the detail says how many. */
const MAX_EXAMPLES = 1000;

const caches = new Map<string, AnalysisCache>();
const reports = new Map<string, Report>();

/**
 * One analysis, with `ng-checkup.config.json` applied the way the CLI applies
 * it, and `offline: true` in the file winning over the plugin's default.
 *
 * @throws The config file's own error (malformed JSON, unknown key), with a message meant for the user.
 */
export async function analyse(request: Extract<Request, { type: 'analyse' }>): Promise<AnalyseResult> {
  const { config, path } = loadConfig(request.root);
  let cache = caches.get(request.root);
  if (!cache) {
    cache = createAnalysisCache();
    caches.set(request.root, cache);
  }
  const report = await runCheckup(request.root, {
    offline: request.offline || config.offline === true,
    maxExamples: MAX_EXAMPLES,
    attributeSelectors: request.attributeSelectors || config.attributeSelectors === true,
    cache,
    ...(config.ignore ? { ignore: config.ignore } : {}),
    ...(config.only ? { only: config.only } : {}),
    ...(config.skip ? { skip: config.skip } : {}),
    ...(config.rules ? { rules: config.rules } : {}),
    ...(config.ignoreDependencies ? { ignoreDependencies: config.ignoreDependencies } : {}),
  });
  reports.set(request.root, report);
  return {
    score: overallScore(report) ?? null,
    version: report.tool.version,
    configPath: path ?? null,
    areas: report.checks.map((check) => ({ id: check.id, title: check.title, grade: check.grade, summary: check.summary })),
    entries: toEntries(report),
  };
}

/** Answers one request; every failure becomes an `ok: false` reply rather than a crashed worker. */
export async function handle(request: Request): Promise<Response> {
  try {
    switch (request.type) {
      case 'analyse':
        return { id: request.id, ok: true, value: await analyse(request) };
      case 'html': {
        const report = reports.get(request.root);
        if (!report) return { id: request.id, ok: false, message: 'No report yet: the first analysis has not finished.' };
        return { id: request.id, ok: true, value: renderHtml(report) };
      }
      case 'reset':
        caches.delete(request.root);
        reports.delete(request.root);
        return { id: request.id, ok: true, value: null };
    }
  } catch (error) {
    return { id: request.id, ok: false, message: error instanceof Error ? error.message : String(error) };
  }
}

/** Starts answering on stdin and stdout. Anything else ng-checkup or a dependency prints goes to stderr, so stdout carries answers only. */
export function serve(): void {
  const write = process.stdout.write.bind(process.stdout);
  for (const method of ['log', 'info', 'warn', 'debug'] as const) console[method] = (...args: unknown[]) => console.error(...args);
  process.stdout.write = ((chunk: unknown, ...rest: unknown[]) => process.stderr.write(chunk as string, ...(rest as []))) as typeof process.stdout.write;
  // Requests run one at a time, in order: the plugin never sends a second analysis before the first answered, and one at a time keeps the cache consistent.
  let queue = Promise.resolve();
  createInterface({ input: process.stdin }).on('line', (line) => {
    if (!line.trim()) return;
    queue = queue.then(async () => {
      let response: Response;
      try {
        response = await handle(JSON.parse(line) as Request);
      } catch (error) {
        response = { id: -1, ok: false, message: `Bad request: ${error instanceof Error ? error.message : String(error)}` };
      }
      write(`${JSON.stringify(response)}\n`);
    });
  });
  // The plugin closes stdin when the project closes; once the last answer is written, nothing keeps the process alive and it ends by itself, with stdout flushed.
}

if (!process.env['VITEST']) serve();
