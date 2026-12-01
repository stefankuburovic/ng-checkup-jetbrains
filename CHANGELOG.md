# Changelog

## 0.1.2

- A plugin icon, `pluginIcon.svg` and `pluginIcon_dark.svg`: the ng-checkup mark, in a deeper ink for the light IDE theme and a lighter one for the dark.
- Bundles ng-checkup 2.4.1. No change to the findings, grades or score the plugin shows.

## 0.1.1

- Findings now show in the editor. 0.1.0 registered its annotator for every language at once, which the IDE does not run for external annotators, so only the tool window and the status bar worked. It is now registered for JavaScript and TypeScript, HTML and Angular templates, JSON, and CSS, SCSS and Less.

## 0.1.0

- First release, with ng-checkup 2.4.0 bundled: every finding at its file and line in the editor, with why it matters and a link to its check on hover; the ng-checkup tool window with the score, the areas that need attention, the findings by area or by file and the selected one's explanation; the score in the status bar; the HTML report from the Tools menu. Runs on open and after each save with the project's Node.js, and reads `ng-checkup.config.json`.
