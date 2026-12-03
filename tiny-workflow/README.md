# Tiny Workflow

`tiny-workflow` extracts reusable BPMN engine capability from the OAuth host while
keeping platform authorization, tenant governance, identity bridging, and business
approval policy in `tiny-oauth-server`.

## Module boundary

- `tiny-workflow-api`: engine-neutral process operations and task context contracts.
- `tiny-workflow-core`: BPMN model validation and controlled normalization.
- `tiny-workflow-camunda7`: the embedded Camunda 7 engine adapter.
- `tiny-workflow-spring-boot-starter`: conditional embedded auto-configuration.
- `tiny-workflow-ui`: reusable Vue 3 workflow pages, BPMN designer/viewer, API
  contracts, templates, and translations.

The embedded host adds `tiny-workflow-spring-boot-starter`. The starter only creates
engine beans when Camunda is on the classpath and `camunda.bpm.enabled` is not false.
It owns no authentication or tenant source: the host must validate active scope and
pass the resolved tenant to the API. This preserves the platform's existing server-side
permission and tenant-isolation boundary.

The OAuth host's identity bridge and smoke adapter may compile against
`org.camunda.bpm:camunda-engine`, while ownership of Camunda Boot runtime setup remains
in `tiny-workflow-spring-boot-starter`. The host must not add a second direct
`camunda-bpm-spring-boot-starter` dependency.

`ProcessEngineService` still contains several legacy `Object`/`Map` return contracts.
They are a compatibility boundary, not the target module API. Replacing them with
explicit deployment, definition, instance, task, history, and engine-info DTOs must be
performed as a versioned contract migration together with the OAuth controllers and UI.

## UI integration

`tiny-workflow-ui` is an npm package named `@tiny-platform/workflow-ui`. The package
owns workflow presentation and browser-side workflow API calls, but it deliberately
does not own login state, Session/Cookie handling, CSRF policy, or tenant authority.
Those capabilities are supplied by the embedding application through the host adapter.

The All-in-One composition root (`tiny-platform-ui`) consumes the package through a
local file dependency. It registers `workflowUiModule`, provides
`workflowHostCapability`, and resolves workflow routes and stable page keys from the
module contribution. `tiny-oauth-server` no longer owns frontend source code.

See [`tiny-workflow-ui/README.md`](tiny-workflow-ui/README.md) for package exports,
host configuration, integration boundaries, and verification commands.

## Verification

From the repository root, the full local All-in-One verification entrypoint is:

```bash
bash tiny-oauth-server/scripts/verify-platform-local-dev-stack.sh
```

For UI-only validation, run from `tiny-platform-ui`:

```bash
npm run type-check
npm run build-only
```
