# ng-checkup for WebStorm and IntelliJ

**[ng-checkup](https://github.com/stefankuburovic/ng-checkup#readme) findings in the editor, for Angular and AngularJS projects.**

![Findings by area in the ng-checkup tool window, with the selected one explained, and underlined in the editor](docs/screenshots/1-findings-by-area.png)

ng-checkup grades an Angular codebase on how far it is from current Angular: the version gap, deprecated APIs, third-party packages, zoneless readiness, signals and standalone adoption, state management, testing, type safety, security, circular dependencies, cognitive complexity and bundle size. This plugin runs it on your project and puts every finding where the code is.

## What you get

- **Findings at their line**, underlined in the editor: warnings for high and medium findings, a faint underline for low ones. Hover one for why it matters, how to fix it, and a link to its check's documentation.
- **The ng-checkup tool window**: the score and the areas that need attention on top (a click shows only that area), every finding in a tree by area (or by file), and the selected finding's explanation beside it. Enter or a double click opens the line; type in the tree to search. Toolbar toggles hide low findings and notes about the run.
- **The score in the status bar**, for example `ng-checkup 85`; a click opens the tool window.
- **Tools | ng-checkup | Open HTML Report**: the full report page in the browser, the same one the CLI writes.

It runs when the project opens and again after each save, re-parsing only the files that changed (on a mid-size app, a run after a save takes a fraction of a second). **Tools | ng-checkup | Run Again** starts over from scratch, for example after switching branches.

## Requirements

- WebStorm or IntelliJ IDEA Ultimate 2025.1 or newer (the plugin needs the bundled JavaScript plugin).
- Node.js 22 or newer: the one set in **Settings | Languages & Frameworks | Node.js**, else `node` on the PATH. ng-checkup 2.4.0 is bundled, so nothing is installed from npm.
- An Angular CLI or Nx workspace (`angular.json`, `nx.json` or `project.json` at the project root), or a `package.json` that depends on Angular or AngularJS. Other projects are left alone.

ng-checkup reads the files on disk; nothing has to be built or installed first. Installed dependencies make the deprecated-API and compatibility checks more precise.

## Configuration

`ng-checkup.config.json` at the project root applies as it does in CI: `ignore`, `only`, `skip`, `offline`, `attributeSelectors`, `ignoreDependencies` and your own `rules`. See the [configuration reference](https://github.com/stefankuburovic/ng-checkup#configuration).

## Privacy

Offline: no request leaves your machine, and the code is read, never run. There is no telemetry.

## The same report in CI

The plugin bundles the [ng-checkup-cli](https://www.npmjs.com/package/ng-checkup-cli) analysis. To grade every pull request, fail on regressions against a baseline, or post the report as a comment, run it in CI:

```bash
npx ng-checkup-cli
```

See the [ng-checkup README](https://github.com/stefankuburovic/ng-checkup#readme) for the GitHub Action, the GitLab component, the container image and the baseline workflow. There is also an extension for [VS Code, Cursor and VSCodium](https://github.com/stefankuburovic/ng-checkup-vscode).

## Building

```bash
./gradlew buildPlugin
```

Builds `build/distributions/ng-checkup-jetbrains-<version>.zip`: the plugin jar and, in `worker/`, ng-checkup bundled with esbuild from `worker/` (Node.js and npm are needed to build). Gradle downloads WebStorm to build against; `-PlocalIde=/Applications/WebStorm.app` uses an installed one instead. The 2025.1 platform needs a Java 21 toolchain; WebStorm's own runtime works: `-Porg.gradle.java.installations.paths=/Applications/WebStorm.app/Contents/jbr/Contents/Home`.

`./gradlew runIde --args=/path/to/an/angular/app` starts a sandbox IDE with the plugin. `cd worker && npm test` tests the mapping from findings to annotations.

## Need help with the upgrade?

ng-checkup tells you where the work is. If you want help doing it, from an AngularJS hybrid to zoneless and signals, start with a free [Angular Health Check](https://stefankuburovic.github.io/#health-check).

## License

MIT
