# LLM Subscription Usage

<table align="center">
  <tr>
    <td align="center">
      <a href="https://plugins.jetbrains.com/plugin/30690-openai-usage-quota">
        <picture>
          <source media="(prefers-color-scheme: dark)" srcset="src/main/resources/META-INF/pluginIcon_dark.svg" />
          <img src="src/main/resources/META-INF/pluginIcon.svg" alt="LLM Subscription Usage on JetBrains Marketplace" width="96" />
        </picture>
      </a>
      <br />
      <strong><a href="https://plugins.jetbrains.com/plugin/30690-openai-usage-quota">LLM Subscription Usage on JetBrains Marketplace</a></strong>
      <br />
      <br />
      <a href="https://plugins.jetbrains.com/plugin/30690-openai-usage-quota">
        <img src="https://img.shields.io/jetbrains/plugin/v/30690" alt="JetBrains Marketplace version" />
      </a>
      <a href="https://plugins.jetbrains.com/plugin/30690-openai-usage-quota">
        <img src="https://img.shields.io/jetbrains/plugin/d/30690" alt="JetBrains Marketplace downloads" />
      </a>
      <a href="https://plugins.jetbrains.com/plugin/30690-openai-usage-quota">
        <img src="https://img.shields.io/jetbrains/plugin/r/rating/30690" alt="JetBrains Marketplace rating" />
      </a>
    </td>
  </tr>
</table>

Track and use your LLM subscriptions directly in IntelliJ IDEA.

- **See your quota** for ChatGPT, Claude, Grok, Copilot & more in the status bar and a detail popup.
- **Use your subscriptions from IDE chat** for web search, media generation, document conversion, and image questions via MCP tools.
- **Complete code in the editor** with a subscription or custom endpoint. The optional local proxy also serves Junie and other OpenAI-compatible clients.
- **Keep AI client configs in sync** with IntelliJ's MCP server URL, which changes port between restarts.

<img src="docs/quota-popup.png" alt="Subscription usage popup with Ollama up to date, Codex refreshing and a failed Claude refresh" width="320" />

## Supported providers

| Provider | Sign-in | Quota | Web search | Images | Video | Voice | Docs | Vision | Proxy | Code completion |
|---|---|:-:|:-:|:-:|:-:|:-:|:-:|:-:|:-:|:-:|
| OpenAI (ChatGPT / Codex) | Browser / device code / access token | ✓ | ✓ | ✓ | — | (✓) | (✓) | ✓ | ✓ | (✓) |
| Claude (Anthropic) | Browser login | ✓ | — | — | — | — | — | — | — | — |
| SuperGrok / xAI | Browser / device code | ✓ | ✓ | ✓ | ✓ | ✓ | (✓) | ✓ | ✓ | (✓) |
| GitHub Copilot | Device code | ✓ | — | — | — | — | (✓) | ✓ | ✓ | ✓ |
| JetBrains AI | Air CLI or experimental browser login | ✓ | — | — | — | — | — | — | — | — |
| Cursor | Session cookie | ✓ | — | — | — | — | — | — | — | — |
| OpenCode (Go / Zen) | Device code | ✓ | — | — | — | — | (✓) | ✓ | ✓ | (✓) |
| Ollama Cloud | API key | ✓ | ✓ | — | — | — | — | ✓ | ✓ | ✓ |
| Z.ai | API key | ✓ | ✓ | ✓ | ✓ | (✓) | ✓ | ✓ | ✓ | (✓) |
| MiniMax | Subscription key + optional MiniMax Code login (Credits) | ✓ | ✓ | ✓ | — | ✓ | — | ✓ | ✓ | (✓) |
| Mistral | Session cookie + API key | ✓ | ✓ | ✓ | — | ✓ | ✓ | ✓ | ✓ | ✓ |
| Kimi | Device code | ✓ | ✓ | — | — | — | — | ✓ | ✓ | (✓) |
| Antigravity (Gemini / Claude / GPT) | AGY CLI login | ✓ | — | — | — | — | — | — | — | — |
| Azure OpenAI / Foundry | Azure CLI login | ✓ | — | — | — | — | ✓ | ✓ | ✓ | (✓) |
| OpenAI-compatible API | Base URL + API key | — | — | — | — | — | (✓) | ✓ | ✓ | (✓) |
| LiteLLM gateway | Base URL + virtual key | ✓ | — | — | — | — | (✓) | ✓ | ✓ | (✓) |

Availability depends on your account and selected model. Search, media, documents, and vision are exposed through MCP.

- **Voice** — speech-to-text and text-to-speech; (✓) means speech-to-text only.
- **Docs** — PDF/image-to-Markdown conversion. ✓ uses a dedicated document/OCR service; (✓) requires a **general-purpose model that accepts PDF files natively**. Image/vision support alone is insufficient for PDF conversion.
- **Vision** — image questions through an image-capable model. PDF support is not required. Select a separate **Vision model** in settings; it defaults to **Off**.
- **Proxy** — use subscriptions in OpenAI-compatible clients for chat and other supported requests.
- **Code completion** — inline suggestions with any proxy-capable provider, even with the proxy off. ✓ means native FIM is available; (✓) means completion via chat; — means unavailable. Custom endpoints can also use native FIM with a compatible model and schema. See [setup and model limits](#inline-code-completion-fim).

Claude, Cursor, JetBrains AI, and Antigravity accounts provide quota tracking only.

## Quick start

1. Install **LLM Subscription Usage** from `Settings` > `Plugins` > `Marketplace`.
2. Open `Settings` > `Tools` > `LLM Subscription Usage` > `Accounts`. Click **Add Account…** or **+** and choose a provider.
3. Sign in or enter the requested credentials, then click **Apply**. Click the status bar indicator for details.

For [inline suggestions](#inline-code-completion-fim), open **Code Completion**. You can use it without JetBrains Air, AI Assistant or the local proxy.

Use the **Indicator** tab to customize the indicator and popup. **MCP URL Sync** keeps client configuration files up to date, and **Proxy** connects other apps to your providers. Both are optional.

## Quota tracking

Hover over the indicator for a summary. Click it or press **Enter** or **Space** when focused to see usage windows and reset times.

The **Refresh** row follows the account order in the popup. A yellow dot under an icon means a refresh is in progress. A red line means the refresh failed. Successful refreshes leave the icon unmarked. Hover over an icon or **+N** to see account names, the last successful update and any errors.

To see several providers at once, choose **Indicator → Status bar → Compact bars**. Under **Quota source**, select the providers to show. Each icon has a vertical bar that shows the provider’s default account quota. A dashed bar means no percentage is available. The bars follow the order in **Accounts**. Hover over a bar for a summary or click it to open the full popup.

<img src="docs/indicator-settings.png" alt="Indicator settings with Compact bars selected and a popup preview showing sample 5-hour and weekly quotas" width="760" />

For a single account, choose **Icon only**, **Percentage bar** (status bar only), **Compact bars** (one vertical bar on the main toolbar) or **Cake diagram**. The percentage bar and cake diagram previews cycle through 0–100% using sample data. The percentage bar uses the plugin logo in the preview and the provider’s icon in the status bar.

Under **Quota source**, choose what to track:

- **Last used** follows the account where a quota refresh most recently detected increased usage. Each limit is checked separately. For example, if weekly usage rises from 40% to 40.2% to 40.6%, the third reading crosses the **0.5 percentage point** threshold.
- **A specific provider** shows its default account.

For Mistral, **Last used** follows whichever of Vibe or included API recorded the latest usage increase, even when the other allowance has higher usage. The choice persists across restarts. If both increase in one refresh, the previous choice is kept because that poll cannot order them. Pinning Mistral directly keeps the existing highest-usage/exhaustion selection.

Under **Quota display → Show**, choose **Used quota** to count up from 0% or **Remaining quota** to count down from 100%. The choice applies to the indicator and the popup.

The **Indicator** and **Popup** sections each have a color menu and a live preview. Try different colors before clicking **Apply**. The popup preview shows 5-hour and weekly limits for a sample subscription.

- **Usage colors** (default): green below 70% used, orange from 70%, red from 90%. The thresholds always follow consumption, even when showing remaining quota.
- **Monochrome**: neutral gray for bars and the cake diagram.
- **IDE progress bar**: the IDE’s standard progress bar in the popup and its progress color on the indicator.

The plugin adjusts its own fills for contrast against the track and surrounding IDE background. **Icon only** keeps the monochrome logo.

Quotas refresh every five minutes, on login, and when opening the popup. Use **Refresh quota** in an account's settings for an immediate update. **Last quota response** shows the provider's reply alongside any error. If a request returns no new response, the previous reply is labeled. During rate limits you can also see the response from before the limit.

Reorder accounts in **Accounts** to change their order in the popup. Use **Show in quota popup** to hide or restore a login. If you have only generic API connections, use **Show in API Connections** instead. Account changes take effect on **Apply**. Plugin-managed credentials are stored in IntelliJ Password Safe.

If you add a second login for the same provider, give each account a unique name, such as **Work** or **Personal**. Under **MCP Tools and Local Proxy**, choose the **Default account**. Enable **Try other accounts when out of quota** to let requests without a specific account use another login. OpenAI-compatible and LiteLLM endpoints stay separate.

### CLI-backed accounts

- **Antigravity:** Install [AGY CLI](https://antigravity.google/docs/cli/install/) 1.1.11 or later, sign in with `agy`, then add Antigravity in settings. It tracks the current CLI account's quota.
- **Azure:** Install the [Azure CLI](https://learn.microsoft.com/en-us/cli/azure/install-azure-cli), run `az login`, then select your subscription and resource in settings. Proxy model IDs are `az-<deployment-name>`. Quota reading needs **Cognitive Services Usages Reader**; proxy use does not require that quota permission.
- **JetBrains AI:** Install [Air CLI](https://www.jetbrains.com/help/air/cli-setup.html) and run `air login`, then add JetBrains AI in settings. The plugin reads `air limit --json` from its current login and selected access source (the older `central` CLI is also detected). One plugin account can use the CLI. Alternatively, select the experimental built-in browser login: it is independent of the CLI, uses undocumented endpoints and may stop working. Load and select a license or workspace if multiple sources are available. Period and top-up credits are shown separately; an organization pool can still block requests.

Each CLI uses its own login and supports one CLI-backed plugin entry. Set the executable path only if automatic detection fails. Azure model access depends on the selected resource and your permissions.

## MCP tools for IDE chat

Enable IntelliJ's built-in MCP server to make these tools available to connected AI clients, including IDE chat, Codex CLI, and OpenCode. Manage individual tools under `Settings` > `Tools` > `MCP Server` > `Exposed Tools`.

| Tool | What it does |
|---|---|
| `subscription_quota` | Check usage for a provider or account; while the provider rate-limits usage reads, the last good reading marked stale |
| `subscription_tools_status` | Check local tool configuration and cached quota for each account |
| `codex_web_search` / `supergrok_web_search` / `mistral_web_search` | Get a web-search answer from the named provider |
| `subscription_web_search` | Get search results from Kimi, Z.ai, MiniMax, or Ollama |
| `subscription_web_fetch` | Read a web page through Ollama, Z.ai, or Kimi |
| `subscription_document_to_markdown` | Convert documents with a configured model or local PDFBox |
| `subscription_vision` | Ask questions about an image using your selected vision model |
| `subscription_image_generation` / `subscription_image_edit` | Generate images, including MiniMax H3 Image; edit existing images through OpenAI/Codex or SuperGrok |
| `subscription_svg_to_png` | Convert a local SVG to PNG without a subscription |
| `subscription_speech_to_text` | Transcribe a local file with OpenAI/Codex, SuperGrok, Mistral, MiniMax, or Z.ai. The first three also accept public audio URLs. |
| `subscription_text_to_speech` / `subscription_list_voices` | Generate speech or list voices. Specify `provider`: `SUPERGROK`, `MISTRAL`, or `MINIMAX`. |
| `subscription_video_generation` / `supergrok_video_generation` | Generate video with SuperGrok or Z.ai |

Pass `capability` to `subscription_tools_status`, for example `LIST_VOICES`, `TEXT_TO_SPEECH`, `WEB_FETCH`, or `IMAGE_EDIT`. `operation_configured` checks the credentials and settings for that operation. `quota_available` appears when a relevant cached limit is known. The check makes no provider requests.

MiniMax Code login can show usage and Credits. Search, media, vision, and proxy requests require a MiniMax subscription key. Choose **CN** to connect directly to the China service. **Auto** tries Global first and tries CN only if Global rejects the key. Proxy chat and MiniMax Code login use Global in Auto mode.

All three audio tools accept `account` by name or ID. Use the same account to list voices and generate speech, especially for saved voices. For Mistral, pass `next_page_token` as `pageToken` to read another page. Use a preset slug or saved voice ID as `voiceId`, or supply a local `refAudioFile` on its own.

![MCP integration](docs/quota-mcp-integration.png)

## PDF to Markdown

Right-click a local PDF in the Project view or editor and choose **Convert PDF to Markdown...**. Pick a provider and an output file. Relative paths start in the PDF’s folder. If the file exists, choose **Replace** or **Edit File Name** to keep your other choices. The resulting Markdown opens in the editor. AI clients can use `subscription_document_to_markdown` for conversion.

- **Document/OCR models** are the preferred choice for text recognition and layout, through Mistral, Z.ai, or an Azure document service.
- **General-purpose models must accept PDFs natively through the selected provider's API.** Being able to read images is not enough. Click **Test** beside **Document model** to check support. These models can be less precise and consume more quota than OCR.
- **PDFBox** extracts embedded text locally, without a subscription. It does not OCR scans, rebuild tables, or export figures; reading order may be wrong.

Set the **Document model** and **Vision model** independently in the account’s settings. Select **Off** to disable either feature for this account. PDFBox remains available. With multiple logins, the conversion and alt text pickers each list the accounts configured for that task. The dialog uses the account and model you select.

Figure options follow the selected model. For OCR, choose **SVG** (default, with PNG fallback), **PNG**, or **provider images**. Crops from the PDF default to 2-point padding and 300 DPI for PNG. OpenAI/Codex and SuperGrok estimate figure regions, so crops can be less accurate. Figures are saved in a separate folder beside the Markdown; the result reports missing images and fallbacks.

Enable **Generate alt text for saved figures** to send each distinct image to the selected vision model once. The same vision setting enables `subscription_vision`. Click **Test** beside **Vision model** to check image input.

## MCP server URL sync

Open **MCP URL Sync** and use **Copy URL** to add IntelliJ’s running Streamable HTTP server to your client. To follow port changes, enable **Sync IntelliJ MCP server URL to config and text files**, click **+**, choose the client config file and select the URL property or enter its path.

Sync updates the existing URL only; it preserves unrelated settings, comments, line endings, and byte order marks in JSON, JSONC, TOML, and YAML. Saved SSE targets get the HTTP URL on their next sync. If the client explicitly selects SSE, change its transport in the client config once.

Use the name you gave the server in place of `intellij`. Numbered path segments are zero-based list indexes. The usual user or workspace locations are shown below; choose the file your client actually loads.

| Client | Config file | URL property | Streamable HTTP setting |
| --- | --- | --- | --- |
| [JetBrains Air](https://www.jetbrains.com/help/air/air-in-ides-extend-agent-capabilities.html#external-mcp-servers) | `~/.jetbrains/mcp/mcp.json` | `mcpServers.intellij.url` | A `url` entry; reload in Air’s MCP Servers settings for new sessions. |
| [Codex](https://developers.openai.com/codex/mcp) | `~/.codex/config.toml` or `.codex/config.toml` in a trusted project | `mcp_servers.intellij.url` | URL in `[mcp_servers.intellij]`. |
| [Claude Code](https://code.claude.com/docs/en/mcp) | `.mcp.json` or `~/.claude.json` | `mcpServers.intellij.url` for project or user scope | `"type": "http"`; `streamable-http` is also accepted. |
| [OpenCode](https://opencode.ai/docs/mcp-servers) | `opencode.json(c)` in the project or `~/.config/opencode/` | `mcp.servers.intellij.url` | `"type": "remote"`. Use the legacy `mcp.intellij.url` path if the file still uses the V1 layout. |
| [Google Antigravity](https://antigravity.google/docs/mcp/) | `~/.gemini/config/mcp_config.json` or `.agents/mcp_config.json` | `mcpServers.intellij.serverUrl` (`url` also accepted) | A `serverUrl` or `url` entry. |
| [Gemini CLI](https://geminicli.com/docs/tools/mcp-server/) and [Qwen Code](https://qwenlm.github.io/qwen-code-docs/en/users/features/mcp/) | `~/.gemini/settings.json` or `~/.qwen/settings.json`; workspace files under `.gemini/` or `.qwen/` | `mcpServers.intellij.httpUrl` | `httpUrl` selects Streamable HTTP. |
| [GitHub Copilot CLI](https://docs.github.com/en/copilot/how-tos/copilot-cli/customize-copilot/add-mcp-servers) and [VS Code Copilot harness](https://code.visualstudio.com/docs/agents/reference/mcp-configuration) | `~/.copilot/mcp-config.json` or `.mcp.json` | `mcpServers.intellij.url` | `"type": "http"`. In VS Code’s older editor-managed `.vscode/mcp.json`, use `servers.intellij.url`. |
| [Cursor and Grok Build Agents Window](https://docs.grok.com/build/agents-window/mcp) | `~/.cursor/mcp.json` or `.cursor/mcp.json` | `mcpServers.intellij.url` | A `url` entry. |
| [Grok Build terminal](https://docs.grok.com/build/features/mcp-servers) | `~/.grok/config.toml` or `.grok/config.toml` | `mcp_servers.intellij.url` | URL in `[mcp_servers.intellij]`. |
| [Pi](https://docs.pi.dev/latest/mcp) and [Kiro](https://kiro.dev/docs/mcp/configuration/) | `~/.pi/agent/mcp.json` or `.pi/mcp.json`; `~/.kiro/settings/mcp.json` or `.kiro/settings/mcp.json` | `mcpServers.intellij.url` | A `url` entry. |
| [Cline](https://docs.cline.bot/mcp/mcp-overview) | `~/.cline/data/settings/cline_mcp_settings.json` (CLI), or open MCP settings in the extension | `mcpServers.intellij.url` | `"type": "streamableHttp"`. |
| [Kilo](https://kilo.ai/docs/automate/mcp/using-in-kilo-code) | `~/.config/kilo/kilo.jsonc` or project `kilo.json(c)` | `mcp.intellij.url` | `"type": "remote"`. |
| [Zed](https://zed.dev/docs/ai/mcp) | Open Zed user settings or use `.zed/settings.json` | `context_servers.intellij.url` | A `url` entry. |
| [Amp](https://ampcode.com/docs/customize/mcp) | `~/.config/amp/settings.json` or `.amp/settings.json` | `/amp.mcpServers/intellij/url` | A `url` entry. The dot is part of the top-level key. |
| [Mistral Vibe](https://docs.mistral.ai/vibe/code/cli/mcp-servers) | Vibe’s `config.toml` | `mcp_servers.0.url` for the first `[[mcp_servers]]` entry | `transport = "streamable-http"`. |
| [Continue](https://docs.continue.dev/customize/deep-dives/mcp) | A YAML file in `.continue/mcpServers/` | `mcpServers.0.url` for the first server | `type: streamable-http`. Continue also accepts the `mcpServers.intellij.url` layout in a JSON file in that folder. |
| [goose](https://goose-docs.ai/docs/getting-started/using-extensions/) | `~/.config/goose/config.yaml` | `extensions.intellij.uri` | `type: streamable_http`. |
| [OpenHands CLI](https://docs.openhands.dev/openhands/usage/cli/mcp-servers) | `~/.openhands/mcp.json` | `mcpServers.intellij.url` | Create the entry using `openhands mcp add intellij --transport http <url>`. |
| [Devin Local](https://docs.devin.ai/desktop/devin-local/customizations#mcp-servers) | `~/.config/devin/mcp_config.json`, `.devin/mcp_config.json`, or `.devin/mcp_config.local.json` | Browse to the URL in the entry created by Devin | Add the server via **Customize → MCPs** as Streamable HTTP. |

Use **Plain text (URL only)** for tools that read a URL from a file. Files ending in `.txt`, `.text`, `.config`, or `.setting` use this format automatically and are created if missing. The file receives only the current URL.

The client must be able to reach IntelliJ on the same host when the endpoint uses loopback. Cloud-only connectors such as [Claude Desktop’s remote connectors](https://support.claude.com/en/articles/11175166-get-started-with-custom-connectors-using-remote-mcp) cannot use that URL directly.

## OpenAI-compatible proxy

The proxy serves your subscriptions and API-key connections as a local OpenAI- and LiteLLM-compatible API. Subscriptions do not offer such an API on their own, so this lets any client or app that takes a base URL and API key use them: JetBrains AI Chat and Junie (where it is tested), other tools, or an app you are developing against an AI API.

1. Open **Proxy**, check **Enable local subscription proxy**, select providers, and click **Apply**. If a provider is missing, click **Manage accounts** to add it. **Available models** lists the model IDs to use in your client.
2. Click **Copy** beside **Base URL** and **API key** to configure your client. The URL reflects the port you entered. Apply port changes before connecting and use the URL **without `/v1`**.
3. For supported agents in JetBrains Air, click **Open Air Accounts** and choose **More Providers → OpenAI**. Paste the proxy URL and key, test the connection, then select that account in the agent session. For Junie CLI, use a LiteLLM provider.

The proxy serves `/v1/chat/completions`, `/v1/responses` where supported, `/v1/completions` for FIM, `/v1/models`, and LiteLLM-style `/v1/model/info`. Image generation, speech, and transcription routes use the same base URL and provider-prefixed model IDs. OpenCode Gemini models are bridged through Google `generateContent`, including streaming, tool calls, and inline image/PDF parts.

For SuperGrok audio, use `sg-grok-tts` or `sg-grok-voice-transcribe-2.0`. For Mistral, use `mi-voxtral-mini-tts-3-0` or `mi-voxtral-mini-transcribe-3`. OpenAI/Codex supports transcription with `oa-gpt-transcribe`. For MiniMax images, use `mm-MiniMax-H3-Image`, `mm-MiniMax-H3-Image-Highspeed`, or the older `mm-image-01`. Access depends on your plan.

For **GPT-6.3 Astra** (`oa-gpt-6.3-astra`), `max` is the highest fixed reasoning effort. `ultra` uses Codex's `xhigh` setting for a single model call. The client handles subagents. For minimum reasoning, use `low`; the proxy maps `none` to `low`. Explicit `disabled` and `persistent` both send Codex's `disabled` value, which still consumes reasoning tokens. [Persistent mode](https://developers.openai.com/codex/long-running-work) also needs a client that manages the task, tools, and time budget.

### Connect another API

1. Add an **OpenAI-compatible** or **LiteLLM** account and name the connection.
2. Enter the API base URL (including `/v1` if required) and API key. Models load automatically; use **Refresh models** to retry.
3. Select a **Chat model** and click **Test** to send a short request with your unsaved settings. If discovery is unavailable, expand **Model IDs (Optional)** and enter one ID per line. A manual list replaces discovery.
4. Optionally select separate **Document** and **Vision** models and use their test buttons. Both default to **Off**; document conversion requires native PDF input.
5. Select the connection under **Code Completion** for editor suggestions or enable it on the **Proxy** tab for Junie and other clients. Click **Apply**.

Keys are saved in Password Safe on Apply; Cancel discards edits. Each endpoint gets stable model IDs (`api-<account-id>/<model-id>`), keeping overlapping catalogs separate. Chat, streaming, tool calls, images, and native PDF parts pass through. Selected vision/PDF capabilities are advertised. Other unknown capabilities and prices stay unset. Generic APIs have no quota tracking; API-only setups show a neutral indicator and connection details with local proxy status.

**LiteLLM** adds Responses support, declared capabilities/prices from `/model/info`, and virtual-key spend/budgets from `/key/info`. Management permissions are optional for chat. Budgets describe the key only; team/user limits may also apply. Click **Check key budget** beside the API key to test the URL and key before Apply. The full reply appears under **Last quota response**.

MCP vision/document calls use upstream model IDs. With multiple connections of one type, pass `account=` with the connection name or ID. The PDF action lists connections individually.

### External FIM clients

For suggestions in this IDE, skip this section and use [Code Completion](#inline-code-completion-fim). The **Proxy** tab has an independent completion model and test. Select **Off** there to disable the external endpoint. Custom connections through the proxy use chat adaptation.

Air provides its own cloud completion and next edit suggestions through JetBrains AI. Its Accounts settings configure agents, not a custom editor FIM endpoint. The proxy’s `/v1/completions` remains available to other FIM clients and to the legacy AI Assistant integration. JetBrains [ends AI Assistant support on January 8, 2027](https://www.jetbrains.com/help/ai-assistant/switch-to-air.html).

On an IDE with legacy AI Assistant enabled:

1. Open `Settings` > `Tools` > `AI Assistant` > `Providers & API keys` > `AI Completion`.
2. Select **OpenAI Compatible** and enter the copied proxy URL (without `/v1`) and API key.
3. Set the model to **`qwen2.5-coder`** and prompt schema to **Auto** (recognized as `(fim) Qwen`). Do not select Zeta/Sweep or Mellum.

`qwen2.5-coder` is the stable completion alias: change the underlying model in this plugin without changing the IDE configuration. Do not use that alias for chat. Older Copilot logins need to reconnect once for native FIM.

### Other proxy options

- **Copilot Auto:** use `gh-auto` on `/v1/chat/completions`. Named models remain available when your plan allows manual selection.
- **Request logging:** enable **Log requests and responses to disk** for debugging. It records full bodies in a temporary folder and prunes old logs. Off by default.

## Inline code completion (FIM)

**You don’t need JetBrains Air, AI Assistant or the local proxy.** LLM Subscription Usage calls your selected model directly. Editor suggestions are off by default, including for existing proxy users.

1. In **Settings → Tools → LLM Subscription Usage → Accounts**, connect a provider. For a custom endpoint, enter its API root, key and, if discovery is unavailable, the model ID.
2. Under **Code Completion**, choose the account and model. Prefer a native FIM model when available. The picker shows how the plugin will send requests and the effective limits.
3. Use **Test AI Completion** to preview a sample Kotlin insertion and latency with the draft settings. The test uses no project files.
4. Choose **Check editor setup** to review competing providers and shortcuts. This local check works before you enable suggestions. Enable inline completion and click **Apply**.
5. Open **Editor → General → Code Completion → Inline** to choose languages, automatic or manual invocation, Focused/Balanced/Creative filtering, comments, multiple lines, completion popup synchronization and exclusions.

<img src="docs/code-completion-settings.png" alt="Code Completion setup with a Qwen Coder model, effective request limits, sample test and editor opt-in" width="520" />

### How to give this plugin priority

IntelliJ has no setting to reorder inline providers. The order of sections on the **Inline** page doesn’t determine priority. LLM Subscription Usage already [requests first priority](src/main/resources/META-INF/plugin.xml). [Other plugins can request it too](https://plugins.jetbrains.com/docs/intellij/plugin-configuration-file.html#idea-plugin__extensions). IntelliJ uses the first provider eligible for each event.

- **For automatic suggestions**, click **Check editor setup** in **Code Completion**. If another plugin takes over, open **Settings → Editor → General → Code Completion → Inline**. Keep **LLM Subscription Usage → Show suggestions automatically as I type** on. Turn off the other provider’s automatic inline suggestions there or in its own settings. You can keep its other features enabled.
- **For a single suggestion**, use **Find Action → Request Subscription Completion** in the editor. This targets LLM Subscription Usage even if another provider comes first. You can assign it a shortcut in **Settings → Keymap**. The IDE’s **Call Inline Completion** action uses the normal provider order.
- **Use the model’s faster service tier** affects request speed and quota usage only. It leaves the provider order unchanged.

**Check editor setup** shows registration order. A listed provider may be inactive for your language or project. Turning off its suggestions can leave it on the list. Plugins that draw their own suggestions outside IntelliJ’s inline completion API may be absent.

The check also reports missing or shared manual shortcuts, the active keymap’s acceptance shortcut and IDE popup settings that affect synchronization. When the IDE supplies a project, it checks trust, pause state and `.noai` markers in the project and module content roots. It sends no code and changes no settings. Apply changes and rerun the check to see updated results.

### Using suggestions

By default, **Tab** accepts a suggestion and **Escape** dismisses it. IntelliJ’s word and line acceptance actions use the current keymap. Next Edit Suggestions are separate from fill-in-the-middle.

**Pause Subscription Completion in This Project** stops automatic and manual suggestions for the current workspace. Toggle it in **Find Action** to pause or resume. The suggestion tooltip also offers pause and model settings.

- **Focused** suggests up to four lines at line endings and before closing punctuation. **Balanced** also fills gaps before existing code, up to twelve lines. **Creative** can complete inside words and uses the configured output limit. Manual invocation skips the automatic trigger checks.
- **Languages** applies to automatic suggestions, manual requests and related files. Search the table by name or extension (for example, `.js`) and select both the file language and its dialect when IntelliJ lists both. **Select visible** and **Clear visible** affect only matching rows. **All others** is off by default, so files such as `.toml`, `.sh` and `.pyw` are skipped. Turning it on also allows newly installed languages. Unchecked languages and file exclusions still apply.
- **Synchronize with the completion popup** includes the selected identifier in the prompt when it continues a word you typed. Matching suggestions already available when the popup opens can also appear in its list. Opening the list never waits for a new network request.
- **Suggest in commit messages** is off by default. When enabled in **Inline**, typing or requesting a suggestion in the IDE’s Commit Message field sends nearby draft text to the selected account. Diffs, project files and commit history are excluded, even when related files are enabled. Language choices apply to files independently. A `.noai` marker in the project or any content root disables commit suggestions. AI Chat input is unsupported.
- **Quota and errors:** Automatic requests pause on a recent exhausted quota reading for the selected model and route, or after a rate limit. A manual request can retry, subject to the requests-per-minute limit and a five-minute pause after three rate-limit responses. Manual failures show a short editor hint. Use **Test AI Completion** for diagnostics with sample code.

**Privacy:** Suggestions can send nearby code and the file name to the selected account. Enable this only in trusted projects whose source you’re allowed to share. **Include related project files** is off by default. When enabled across trusted projects, it adds up to three excerpts within one quarter of the input budget.

Enclosing declarations and resolved references take priority, including definitions in closed files. For example, when you type `cart.subt`, the plugin can follow `Basket cart` to `Basket` and include the part of the class that declares `subtotalInCents()`. When filling a gap, it also checks references after the caret on the same line. Open files and recent edits qualify when their names or identifiers match nearby code.

An empty `.noai` in the project root disables editor completion for that project. A `.noai` in a module content root excludes that root. The plugin also skips excluded roots, symbolic links within those roots, common private keys and environment files. Configure additional comma-separated globs (for example `*.secret, private/**`) under Inline. These filters cannot detect secrets embedded in other source files. The editor uses its own exclusions independently of AI Assistant’s `.aiignore`.

All model, document, vision, and completion tests use the current unsaved settings and call the provider directly. Apply saves the configuration for regular use.

- **Native FIM (fill-in-the-middle):** the model directly generates missing code between the text before and after your cursor. Available with GitHub Copilot completion models, Mistral Codestral/FIM, and Ollama Cloud `deepseek-v4.1-flash`.
- **Adapted via chat:** other eligible models, including Claude models available through Copilot or OpenCode, receive the code before and after the cursor as a chat request. Suggestions may take seconds and consume chat quota; quality varies by model.
- **Model availability:** the picker lists eligible models for the selected login. Editor requests stay on that account.
- **Advanced settings → Prompt schema** appears for OpenAI-compatible and LiteLLM accounts. **Auto** recognizes common FIM model names. For aliases, select **Native FIM** for separate `prompt` and `suffix` fields, a model family for a single formatted `prompt` sent to `/completions`, or **Adapted via chat** for `/chat/completions`.
- **Advanced settings → Limits:** editor defaults are 4,096 estimated input tokens, 512 output tokens, 20 requests/minute and a 10-second timeout. The input estimate includes prompt instructions and related files at three characters per token. Actual token counts vary. The plugin reserves space for output within advertised model limits. Native FIM requests use at most 64 output tokens for single-line suggestions, 128 for Focused and 256 for Balanced. Creative and chat requests use the configured output limit, subject to model limits.

## Troubleshooting

**"Port 1455 is already in use"** — another process is using the OpenAI login callback port. Stop it and retry the login.

**"Not logged in"** — open the plugin settings and start the sign-in flow for that provider again.

**Quota fetch errors or wrong numbers** — check **Last quota response** in the account's settings and [open an issue](https://github.com/moritzfl/llm-subscription-usage-intellij/issues/new/choose) with sensitive information removed from the response.

## Development

Use JDK 21 and the Gradle wrapper. Kotlin sources and Gradle Kotlin scripts use ktfmt's KotlinLang style (four-space indentation).

```sh
./gradlew ktfmtFormat  # Format Kotlin sources and scripts
./gradlew check        # Check formatting and run tests
./gradlew test -PeditorFixture  # Run IntelliJ editor integration tests in a separate JVM
./gradlew verifyPlugin buildPlugin
```

CI runs `ktfmtCheck`, the regular tests and the isolated IntelliJ editor fixture. See [Code completion architecture](docs/code-completion.md) for request ownership, privacy checks and test coverage.

Standalone custom API: use `--provider=openai-compatible` with `COMPATIBLE_PROXY_BASE_URL`, `COMPATIBLE_PROXY_API_KEY`, and optional comma-separated `COMPATIBLE_PROXY_MODELS`. LiteLLM uses `--provider=litellm` and `LITELLM_PROXY_*`. Both accept optional `*_PROXY_VISION_MODEL` and `*_PROXY_DOCUMENT_MODEL` selections.

The proxy builds on the initial design of [AIProxyOauth](https://github.com/skanga/AIProxyOauth), adapted to Kotlin and extended for multiple providers and clients.
