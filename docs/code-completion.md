# Code completion architecture

The editor and settings preview call the selected account’s provider in process through `DirectFim`. Both work with the local proxy disabled. `COMPLETIONS` and `FIM_COMPLETIONS` describe upstream capabilities used by the editor. `SubscriptionModelCatalog.proxyModels()` limits public discovery, the Proxy tab and the standalone model list to routes served by the local proxy. Completion-only models remain available under Code Completion.

## Legacy AI Assistant comparison

The reference is JetBrains' [custom completion provider](https://www.jetbrains.com/help/ai-assistant/use-custom-models.html#ai-completion-provider) and [editor behavior](https://www.jetbrains.com/help/ai-assistant/code-completion.html). In the Full Line plugin bundled with IntelliJ IDEA builds 261.27258.209 and 263.9005.84, `ThirdPartyModelSelectionStrategy` requires `MAIN_EDITOR`. Commit messages and AI Chat have separate JetBrains cloud clients. This plugin adds draft completion independently.

| Legacy control or behavior | LLM Subscription Usage | Regression coverage |
| --- | --- | --- |
| API key, URL, model, connection test | Reuse an account. Test AI Completion requests an insertion with the draft model and a fixed sample. | `CompletionSettingsTest`, `CompletionSettingsPanelTest`, `DirectFimTest` |
| Model context, output limit and prompt schema | Advanced settings separate input and output limits. Auto selects a known format; custom endpoints also offer explicit FIM schemas. | `DirectFimTest` |
| Automatic and manual invocation, Tab, partial acceptance and dismissal | Editor suggestions require opt-in. IntelliJ handles the editing actions. Request Subscription Completion targets this provider even when another provider comes first. | `SubscriptionEditorFixtureTest` |
| Language selection and All others | A searchable table shows installed languages and their extensions. All others defaults to off for both the current file and related sources. | `CompletionSettingsTest`, `LanguageEditorFixtureTest` |
| Comments, multiple lines, completion popup | Inline settings control comments and multiple lines. Popup completion can reuse a matching suggestion and extend a selected identifier. | `SubscriptionEditorFixtureTest`, `InsertionFilterTest` |
| Commit messages | Separate opt-in for inline insertion in the IDE’s Commit Message field. Only text around the caret in the draft goes to the completion account. | `CommitMessageEditorFixtureTest` |
| AI Chat input | Unsupported. The platform’s [editor type resolver](https://github.com/JetBrains/intellij-community/blob/idea/261.27258.209/platform/platform-impl/codeinsight-inline/src/com/intellij/codeInsight/inline/completion/editor/InlineCompletionEditorType.kt) is internal. The plugin does not infer a chat prompt from a file name or inspect another plugin’s private editor keys. | Other text fields stay excluded. |
| Focused, Balanced and Creative | These policies vary automatic triggers, line limits and repetition filtering. JetBrains' learned filtering and model ranking are proprietary. | `InsertionFilterTest`, `DirectFimTest` |
| Project-aware completion | Related files require separate opt-in. The editor uses IntelliJ references, enclosing declarations and bounded excerpts from relevant open or recently edited files. | `JavaEditorFixtureTest`, `SubscriptionEditorFixtureTest`, `RelatedSymbolsTest` |

JetBrains' local model downloads and next edit prediction are separate from FIM. The fixtures check observable behavior; they cannot establish equal model quality.

## Where to make a change

| Concern | Owner |
| --- | --- |
| Account, model, schema and limits | `CompletionSettingsPanel` edits a `CompletionProfile`. `completionCatalog` binds one account, including its endpoint and draft key. |
| Editor setup check | `CompletionSetupCheck` reads the inline extension list, active keymap, IDE popup settings and available project state on demand. It never simulates editor events, reads another plugin’s settings files or calls a model. |
| Invocation, language selection, privacy and filtering preferences | `SubscriptionInlineConfigurable` edits `InlinePreferences`. `CompletionLanguageSettings` keeps exclusions by language ID across sorting and filtering. `SettingsApplyCoordinator` publishes applied changes. |
| IntelliJ events and insertion | `SubscriptionInlineProvider` supplies gray text. IntelliJ owns rendering, key bindings, acceptance and partial acceptance. `SubscriptionPopupContributor` reuses a matching result. |
| VCS field | `CommitMessageCompletion` handles typed and manual requests only when the editor’s document is exactly the one exposed by [VcsDataKeys.COMMIT_MESSAGE_DOCUMENT](https://github.com/JetBrains/intellij-community/blob/idea/263.9005.84/platform/vcs-impl/src/com/intellij/openapi/vcs/ui/CommitMessage.java). `CommitSuggestion` uses IntelliJ’s gray text renderer and field-local shortcuts while a suggestion is visible. |
| Source selection | `CompletionLanguages` pairs IntelliJ language IDs with the [default extensions](https://www.jetbrains.com/help/ai-assistant/code-completion.html#languages-and-corresponding-file-types). `CompletionFiles` checks access and captures the caret window. `RelatedSymbols` finds nearby identifiers, member accesses and relevant imports. `ProjectCompletionContext` resolves references and ranks bounded excerpts. |
| Request lifecycle | `EditorCompletionService` owns cancellation, the account catalog cache, pacing and per-editor `CompletionHistory`. `EditorInference` applies rate limits, quota checks and timeouts. |
| Model protocol | `DirectFim` resolves the model and route once. `CompletionFormat` budgets and encodes the prompt. `proxy.fim` owns shared payload construction, model eligibility and sanitization. `InsertionFilter` reconciles editor punctuation and line limits. |
| Provider-specific behavior | Register the provider in `ProviderCatalog`. Its `SubscriptionProxyProvider` handles auth, upstream routing and response adaptation. `callDirect` bridges that contract to in-process callers. |

## Invariants

- Keep provider selection cheap. IntelliJ can stop at the first enabled provider. Capture editor text in a cancellable read action, then release the read lock before discovery or inference.
- Check trust, pause state, language and file exclusions before collecting text. Apply source rules to each related document. `EditorSnapshot` checks permissions and source versions again after model discovery, before any code is sent. Only resolve references with committed PSI and available indexes. Never wait for indexing or scan a project on a keystroke.
- Commit messages have no single content root. `CommitMessageOrigin` checks `.noai` in the project and every content root before reading a draft and again before inference. It never consults changes, project context, lookup items or the commit history. Automatic suggestions require a typing event, so loading a draft alone cannot send it.
- Require both a recognized language ID and a matching extension by default. Check the file type and the PSI language when available: for example, `.js` can use JavaScript and ECMAScript 6. A plain-text fallback for an unknown extension or a new language handling `.java` requires **All others**. Explicit language exclusions take precedence, including exclusions saved while a language plugin was installed.
- When a member access resolves to a local field, parameter or zero-argument method, check its explicit type once. For example, `cart().subt` can lead through `Basket<String> cart()` to `subtotalInCents()` in a closed `Basket.java`. With at least two characters of the member name, inspect up to 384 direct PSI children for a matching declaration to center the excerpt on. The lookup also considers up to three identifiers after the caret on the same line. For declarations outside the caret window in the current file, combine up to three declaration lines into one excerpt. Inferred types, nested generics and chained expressions may have no usable declaration.
- Keep requests pinned to the selected account. A quota limit can suppress inference; it must never move source code to another account. Keep provider bodies, prompts and exception text out of editor hints and logs.
- Emit only extensions of already displayed text. Discard results after settings or document changes. The popup checks cached source versions without loading documents or invoking the model.
- Capture test drafts on the EDT. Run the fixed sample in the background through `DirectFim`, using the selected account, editor schema, streaming adaptation and insertion filter. Preview and editor requests share this direct path; neither needs an external completion endpoint.

## Verification

`ArchitectureBoundariesTest` checks production bytecode for dependencies on HTTP handlers, concrete providers and settings panels. `DirectFimTest` exercises native and chat payloads, split streams and cancellation. `EditorInferenceTest` covers quota routing, manual retries and timeouts. `CompletionSettingsPanelTest` checks draft behavior and writes setup screenshots under `build/reports/ui`.

Run `./gradlew test -PeditorFixture` separately. The IntelliJ fixtures own the application instance and use a loopback model server. `SubscriptionEditorFixtureTest` exercises editor actions, acceptance, popup reuse and project exclusions. A competing test provider and a temporary keymap exercise setup checks and targeted manual requests.

The platform’s [provider contract](https://github.com/JetBrains/intellij-community/blob/idea/261.27258.209/platform/platform-impl/codeinsight-inline/src/com/intellij/codeInsight/inline/completion/InlineCompletionProvider.kt) restricts the public provider path to main editors. [Test mode](https://github.com/JetBrains/intellij-community/blob/idea/261.27258.209/platform/platform-impl/codeinsight-inline/src/com/intellij/codeInsight/inline/completion/listeners/InlineCompletionEditorListener.kt) also installs handlers on untyped editors. `CommitMessageEditorFixtureTest` removes that handler from a real VCS field before testing the separate path.

`JavaEditorFixtureTest` loads the bundled Java plugin for tests only. It keeps reference targets closed, checks the Qwen prompt received by the server, accepts the suggestion with Tab and checks the resulting Java syntax and references. Closed files prevent the open-file fallback from hiding a broken lookup. Live account behavior and interactions with third-party plugins require separate IDE testing.

### Checking a model with related context

Use a disposable Java project with two files in the same source root. Keep `Basket.java` closed:

```java
public interface Basket {
    int subtotalInCents();
}
```

In `Checkout.java`, replace `<caret>` with the insertion point:

```java
class Checkout {
    int total(Basket cart) {
        return cart.<caret>;
    }
}
```

Invoke **Request Subscription Completion** with **Include related project files** off, then repeat from the same starting text with it on. After accepting each suggestion, use **Go to Declaration** on the inserted method. A syntactically valid call can still refer to a missing method.

In a local IntelliJ fixture with [Qwen2.5-Coder-0.5B, 4-bit](https://huggingface.co/mlx-community/Qwen2.5-Coder-0.5B-4bit/tree/f8c367d0fcad27da91fdc1e8be675ad3c7b08e0a) and greedy decoding, the first call produced `getTotal()` (unresolved). With the interface in the prompt, the model produced `subtotalInCents()` followed by a file separator and more text. Tab inserted only the call, which resolved to `Basket.java`. This example illustrates the check; other models can produce different results.
