# Code completion architecture

The editor and the settings preview call a subscription provider in process. They work with the local proxy disabled. The external `/v1/completions` endpoint has its own model selection, request limits and HTTP lifecycle.

## Where to make a change

| Concern | Owner |
| --- | --- |
| Account, model, schema and limits | `CompletionSettingsPanel` edits a `CompletionProfile`. `completionCatalog` binds one account, including its endpoint and draft key. |
| Editor setup check | `CompletionSetupCheck` reads the inline extension list, active keymap, IDE popup settings and available project state on demand. It never simulates editor events, reads another plugin’s settings files or calls a model. |
| Invocation, language selection, privacy and filtering preferences | `SubscriptionInlineConfigurable` edits `InlinePreferences`. `SettingsApplyCoordinator` publishes applied changes. |
| IntelliJ events and insertion | `SubscriptionInlineProvider` supplies gray text. IntelliJ owns rendering, key bindings, acceptance and partial acceptance. `SubscriptionPopupContributor` reuses a matching result. |
| Source selection | `CompletionFiles` checks access and captures the caret window. `ProjectCompletionContext` resolves references and ranks bounded excerpts with `RelatedSymbols`. |
| Request lifecycle | `EditorCompletionService` owns cancellation, the account catalog cache, pacing and per-editor `CompletionHistory`. `EditorInference` applies rate limits, quota checks and timeouts. |
| Model protocol | `DirectFim` resolves the model and route once. `CompletionFormat` budgets and encodes the prompt. `proxy.fim` owns shared payload construction, model eligibility and sanitization. `InsertionFilter` reconciles editor punctuation and line limits. |
| Provider-specific behavior | Register the provider in `ProviderCatalog`. Its `SubscriptionProxyProvider` handles auth, upstream routing and response adaptation. `callDirect` bridges that contract to in-process callers. |

## Invariants

- Keep provider selection cheap. IntelliJ can stop at the first enabled provider. Capture editor text in a cancellable read action, then release the read lock before discovery or inference.
- Check trust, pause state, language and file exclusions before collecting text. Apply source rules to each related document. `EditorSnapshot` checks permissions and source versions again after model discovery, before any code is sent. Only resolve references with committed PSI and available indexes. Never wait for indexing or scan a project on a keystroke.
- Keep requests pinned to the selected account. A quota limit can suppress inference; it must never move source code to another account. Keep provider bodies, prompts and exception text out of editor hints and logs.
- Emit only extensions of already displayed text. Discard results after settings or document changes. The popup checks cached source versions without loading documents or invoking the model.
- Capture test drafts on the EDT. Run the fixed sample in the background. `CompletionTarget.Editor` exercises the editor schema, stream and insertion filter; `CompletionTarget.Proxy` follows the external endpoint’s advertised format.

## Verification

`ArchitectureBoundariesTest` checks production bytecode for dependencies on HTTP handlers, concrete providers and settings panels. `DirectFimTest` exercises native and chat payloads, split streams and cancellation. `EditorInferenceTest` covers quota routing, manual retries and timeouts. `CompletionSettingsPanelTest` checks draft behavior and writes setup screenshots under `build/reports/ui`.

Run `./gradlew test -PeditorFixture` separately. The IntelliJ fixture owns the application instance and uses a loopback model server. It exercises editor actions, acceptance, popup reuse and project exclusions. A competing test provider and a temporary keymap exercise setup checks and targeted manual requests. Live account behavior and interactions with third-party plugins require separate IDE testing.
