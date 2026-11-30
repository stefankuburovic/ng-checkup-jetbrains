// Bundles the worker into one CommonJS file under dist/, which Gradle copies
// into the plugin next to its jar (see build.gradle.kts).
//
// ng-checkup reads its own name and version from `new URL('../package.json',
// import.meta.url)`. In a CommonJS bundle `import.meta.url` is empty and the
// report would say "ng-checkup 0.0.0", so the bundle gets a URL that points at
// a copy of ng-checkup's package.json under dist/ng-checkup/, as in the VS
// Code extension.
import { build } from 'esbuild';
import { copyFileSync, mkdirSync, rmSync } from 'node:fs';

const production = process.argv.includes('--production');

rmSync('dist', { recursive: true, force: true });
await build({
  entryPoints: ['src/worker.ts'],
  outfile: 'dist/worker.cjs',
  bundle: true,
  platform: 'node',
  format: 'cjs',
  target: 'node20',
  sourcemap: !production,
  minify: production,
  logLevel: 'info',
  define: { 'import.meta.url': '__ngCheckupModuleUrl' },
  banner: { js: "var __ngCheckupModuleUrl = require('node:url').pathToFileURL(require('node:path').join(__dirname, 'ng-checkup', 'dist', 'index.js')).href;" },
});
mkdirSync('dist/ng-checkup', { recursive: true });
copyFileSync('node_modules/ng-checkup-cli/package.json', 'dist/ng-checkup/package.json');
