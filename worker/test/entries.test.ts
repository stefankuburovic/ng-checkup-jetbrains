import type { Report } from 'ng-checkup-cli';
import { DOCS_URL, toEntries } from '../src/entries.js';

const report = (findings: Report['checks'][number]['findings']): Pick<Report, 'checks'> => ({
  checks: [{ id: 'components', title: 'Components & templates', grade: 'good', summary: '', metrics: [], findings }],
});

describe('toEntries', () => {
  it('puts each listed location on its zero-based line, with the area in the message and a docs link', () => {
    const entries = toEntries(report([{ severity: 'low', message: '2 `<img>`s without `NgOptimizedImage`', detail: 'Use ngSrc.', files: [{ path: 'src/a.html', line: 3 }, { path: 'src/b.html' }], count: 2 }]));
    expect(entries).toEqual([
      { path: 'src/a.html', line: 2, level: 'weak', message: '2 `<img>`s without `NgOptimizedImage` (Components & templates)', detail: 'Use ngSrc.', checkId: 'components', docsUrl: `${DOCS_URL}#components` },
      { path: 'src/b.html', line: 0, level: 'weak', message: '2 `<img>`s without `NgOptimizedImage` (Components & templates)', detail: 'Use ngSrc.', checkId: 'components', docsUrl: `${DOCS_URL}#components` },
    ]);
  });

  it('puts a finding without files on package.json, maps severities and says how many locations were left out', () => {
    const entries = toEntries(report([
      { severity: 'high', message: 'a' },
      { severity: 'medium', message: 'b', files: [{ path: 'x.ts', line: 1 }], count: 3 },
      { severity: 'info', message: 'c', files: [{ path: 'x.ts', line: 1 }] },
    ]));
    expect(entries.map((entry) => [entry.path, entry.level])).toEqual([['package.json', 'warning'], ['x.ts', 'warning'], ['x.ts', 'info']]);
    expect(entries[1]!.detail).toBe('2 more locations not listed.');
  });

  it('shows the same finding on the same line once', () => {
    expect(toEntries(report([{ severity: 'low', message: 'a', files: [{ path: 'x.ts', line: 4 }, { path: 'x.ts', line: 4 }] }]))).toHaveLength(1);
  });
});
