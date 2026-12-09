// @bpmn-io/properties-panel 3.52.0 ships dist/index.js without a root .d.ts; only
// the bundled /preact subpath carries types. The workflow-ui workspace package keeps
// its own ambient copy at src/types/properties-panel.d.ts, but tsconfig.app.json only
// includes src/ and packages/, so that copy never enters the host program while the
// symlinked workflow-ui sources do -> TS7016 on the bare import. Keep the same minimal
// surface here so the host type-check is clean. Subpath modules intentionally omitted.
declare module '@bpmn-io/properties-panel' {
  export const Group: any
  export const TextFieldEntry: any
  export const SelectEntry: any
  export const isTextFieldEntryEdited: any
  export const isSelectEntryEdited: any
}
