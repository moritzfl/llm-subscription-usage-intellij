# LLM Subscription Usage Changelog

## [Unreleased]

## [2.0.1] - 2026-12-23

- **Code Completion:** Deselecting a model now clears and disables the enable checkbox. Fill-in-the-middle suggestions no longer repeat or prematurely insert block-comment closers such as Javadoc `*/` when the existing suffix already closes the comment.

## [2.0.0] - 2026-12-20

- Streaming chat now returns the answer when a Responses provider sends text only in the final event.
- **Code Completion:** Get inline suggestions from a selected subscription or custom FIM endpoint without JetBrains Air, AI Assistant or the local proxy. Preview the model and check provider order, popup settings and shortcut conflicts before enabling suggestions. Setup checks group project warnings, provider order, and shortcut guidance into labeled sections. Under **Editor → General → Code Completion → Inline**, search by language or file extension and configure automatic or manual suggestions, comments, multiline behavior, filtering and file exclusions. Commit message suggestions, related project context and **Languages → All others** are off by default. Pause suggestions per project from the tooltip or Find Action, or add a `.noai` file to the project root. **Breaking change for external FIM clients:** the local proxy no longer serves `/v1/completions` or `/completions` or advertises the `qwen2.5-coder` alias. Select an account and model under **Tools → LLM Subscription Usage → Code Completion** and enable inline completion; upgrading leaves editor suggestions off. Other FIM clients need a separate endpoint.

## [1.35.0] - 2026-12-20

- Choose **Usage colors**, **Monochrome**, or **IDE progress bar** separately for the indicator and popup. Usage colors adapt to the IDE theme for better contrast and turn orange at 70% used and red at 90%. Existing monochrome settings carry over to both displays.
- The **Indicator** tab now has three sections: **Quota display**, **Indicator**, and **Popup**. Use **Show** to switch between **Used quota** and **Remaining quota**. Live previews show the indicator and a sample subscription with limits and reset times.
- The new monochrome plugin logo pairs a usage gauge with a star. The percentage bar preview always uses this logo, while the live bar shows the provider’s icon.
- JetBrains AI browser login can recover when a license token expires or another IDE refreshes the session. Temporary sign-in failures keep the last quota visible. Settings distinguish a login check in progress from an expired login.
- **Audio:** OpenAI/Codex transcription stays available. Removed experimental Codex speech output and its bundled WebRTC libraries. For `subscription_text_to_speech` and `subscription_list_voices`, specify `provider`: `SUPERGROK`, `MISTRAL`, or `MINIMAX`.
- All three MCP audio tools accept an account name or ID. Mistral defaults to Voxtral Mini Transcribe 3, lists preset and saved voices with pagination, and accepts reference audio on its own. MiniMax requests the full voice list. SuperGrok detects the language for speech synthesis, and the proxy lists its speech and transcription models.
- `subscription_tools_status` reports each account’s configuration separately from cached quota. It checks for a MiniMax subscription key before reporting search, media, vision, or proxy access as configured.
- `subscription_quota` keeps logins separate. When rate-limited, it returns the last successful reading marked stale, or an error if none exists. This also covers SuperGrok and LiteLLM.
- MiniMax image generation uses H3 Image. The proxy also offers H3 Image Highspeed and retains `mm-image-01`. Failed downloads no longer resubmit MiniMax or SuperGrok generation requests.
- MiniMax can read M Plan’s percentage-only quota report. Image generation, M4 and DeepSeek Flash stay available after the five-hour limit when weekly quota remains. MiniMax tools and the proxy use `api.minimax.cn` for China. In Auto mode, key checks try CN only if Global rejects the key.

## [1.34.0] - 2026-12-18

- Add **Indicator → Show remaining quota** to count down from 100% instead of up from 0%. Popup bars, the percentage bar, compact bars, and the cake diagram follow the setting. Empty quotas keep a neutral track, and missing or unreliable provider percentages stay unavailable instead of being treated as zero.
- Add **Indicator → Use monochrome quota display** to switch popup bars, indicator bars, elapsed tracks, and the cake diagram to high-contrast neutral gray instead of severity colors.
- **Indicator → Last used** now follows the most recently used Mistral allowance (Vibe or included API), even when the other allowance has higher usage. The window choice persists across restarts, and same-poll ties keep the previous choice; pinning Mistral keeps the existing selection.

## [1.33.0] - 2026-12-17

- Indicator settings label the **Main toolbar** (top right) and **Status bar** (bottom of window). The toolbar indicator updates while idle, and the popup stays on screen as quota details load. You can also open it from the toolbar overflow menu.
- Choose **Indicator → Compact bars** for vertical usage bars. On the main toolbar, track one provider or choose **Last used**. On the status bar, show a bar for each selected provider’s default account. Hover for a summary or click any bar to open the full popup.
- The quota popup opens without highlighting the Settings gear. Press **Tab** to reach the gear and any available reset actions.
- Use **Show** or **Hide** to check the proxy API key without shifting nearby controls. The key is hidden again when you leave the tab, apply settings or generate a new key.

## [1.32.0] - 2026-12-16

- Use **Accounts** to set up logins and choose which ones appear in the popup, even in API-only setups. Settings flag blank or duplicate names as you type and open the affected account if validation fails.
- In **Indicator**, choose a location and click one of three style previews. The percentage bar and cake diagram animate with sample data. The **Quota source** dropdown lets you follow the last active account or pin a provider and explains how **Last used** detects activity.
- The popup’s **Refresh** row shows a yellow dot while an account refreshes, a red line on failure and no marker on success. Hover over an icon for the last successful update and any error. A failed refresh no longer makes a cached reading look fresh.
- The popup keeps account names visible on errors, distinguishes loading from missing data and explains how to restore hidden accounts. Codex, Claude and SuperGrok name the account before you confirm a limit reset.
- Press Enter or Space to open the usage popup or a warning explanation. Right-clicking the indicator no longer opens the popup.
- **Last quota response** shows errors alongside the provider’s reply and labels previous responses after failed requests. Refreshes preserve your text selection when the response hasn’t changed.
- Copy the verification URL and code separately during device login, including for Kimi and OpenCode. Claude shows the code field during sign-in. Codex lets you correct an invalid token without reopening the dialog.
- Check a LiteLLM key’s budget beside the API key, independently of model discovery. Editing the URL or key pauses quota refreshes in the form until you apply or revert the changes.
- Document, vision and completion model pickers show **Off** instead of a dash. Compact **Test** buttons leave more room for model names. Hover over a picker to see the full selection.
- Copy the running MCP server URL from **MCP URL Sync**. Incomplete targets stay visible and **Apply** takes you to the field that needs fixing. Plain text targets indicate that sync replaces the whole file.
- The **Proxy** tab shows and copies the URL for the port you entered, lists configured providers and reveals completion options when you select a model. It flags invalid ports and completion limits instead of silently replacing them.
- **Convert PDF to Markdown** uses the accounts and models you select for conversion and alt text. Figure options adapt to the model and format. If the output file exists, you can change the name without losing your choices. Warnings and failure reasons appear above **Details**.
- Mistral vision checks the API key used for image requests, so accounts with only a quota session no longer appear as options for alt text.

## [1.31.1] - 2026-12-15

- GPT-6.3 Astra (`oa-gpt-6.3-astra`) is the new OpenAI/Codex proxy default and appears in the model pickers. It accepts WAV and MP3 input. Explicit `persistent` and `disabled` requests use Codex’s `disabled` setting, which still consumes reasoning tokens. The client manages long-running tasks.
- Fix HTTP 400 errors when selecting Ultra on Codex models. Ultra works without subagents: the proxy sends `xhigh` or `max` for the individual request. The client controls subagents.
- Use GLM-5.4 by default on the Z.ai Coding Plan when available. Report image support for GLM-5.4 and GLM-5.3-Flash and map unsupported reasoning settings to levels GLM-5.4 accepts.
- Report image support and token limits for MiniMax M3, M3.1 Flash, M4 and DeepSeek-Flash. Turning off reasoning selects `low` on M4 and M3.1 Flash and disables thinking on M3 and DeepSeek-Flash.
- Use OpenCode Go and Zen catalogs to select the right chat protocol and report reasoning levels, tool support, image and PDF inputs, and token limits. Exclude non-chat models and preserve reasoning effort when translating chat requests to Anthropic Messages.
- Offer only the reasoning levels shared by LiteLLM deployments that report them. Respect Azure GPT models that require explicit support for `none`.
- Refresh the client versions reported to Claude, Kimi, and GitHub Copilot.

## [1.31.0] - 2026-12-11

- Track JetBrains AI quota in the status bar, popup, and `subscription_quota`. Use the current Air/Central CLI login or an independent, unofficial experimental browser login; select a license or workspace when needed. Period credits, top-ups, and refill times are shown separately.

## [1.30.0] - 2026-12-10

- Make the quota widget fit alongside other status-bar indicators. A slightly smaller percentage and reset label keeps both tracks easy to see; the tracks slim down only when vertical space is tight.
- MCP URL sync now uses Streamable HTTP only. Saved SSE targets receive the HTTP URL on their next sync; clients configured explicitly for SSE need a one-time transport change. Sync accepts JSONC, preserves byte order marks, comments, and line endings, and can update URLs inside TOML and YAML lists.
- Open Air Accounts from the proxy settings to connect supported Air agents. The legacy AI Assistant settings link is shown only when AI Assistant is enabled; Air’s built-in editor completion uses JetBrains AI.

## [1.29.0] - 2026-12-08

- Sync the IntelliJ MCP server URL to plain text files: choose **Plain text (URL only)** as the format of a sync target, or use a `.txt`, `.text`, `.config`, or `.setting` file, and the file receives only the current URL as its content. Missing files are created.

## [1.28.3] - 2026-12-05

- Show only the used percentage and the reset time for Mistral's included API and Mistral Vibe allowances, like the other providers. The euro allowance is still available in the hover text.
- Refresh the client versions reported to Claude, Kimi, and GitHub Copilot.

## [1.28.2] - 2026-11-21

- Add GPT-6.2 Sol and Astra to the OpenAI/Codex proxy and model pickers. Sol is the default for proxy requests that omit a model. Both models use `low` when asked for no reasoning, and the proxy advertises their Codex reasoning levels and input limits.
- Show the Go Teams plan name in OpenCode quota details instead of labeling it as Go.
- Refresh the client versions reported to Claude, Kimi, and GitHub Copilot.

## [1.28.1] - 2026-11-14

- Claude limit resets are grouped the way claude.ai shows them, for example "Full reset" and "Fable reset · 3 left", so identical resets no longer fill the chooser. Fable resets now say what they actually do: they refill your 5-hour and Fable limits and return what Fable used to your weekly limit, but do not fully reset your weekly limit. A clock marks the kind that expires first, grant names appear on hover, and long text wraps instead of being cut off.

## [1.28.0] - 2026-11-13

- Simplify Claude limit resets: the popup summarizes available resets and their limits, while a scrollable chooser shows each reset's scope, expiry, and availability before you explicitly select one.
- Save every setting the same way: API keys and session cookies for Ollama, Z.ai, MiniMax, Mistral, and Cursor are now normal fields that Apply or OK stores in Password Safe and Cancel discards, like URLs, models, and regions. The separate Save and Clear buttons are gone; empty a field and apply to remove its key. A note under each field says whether the value is stored, will be saved, or will be removed when you apply, and a Check button asks the provider whether it accepts the typed value without saving it. Above the quota response, a note says when it does not reflect the dialog yet: a new account loads its quota after Apply, and quota keeps using the stored key or cookie until you apply a new one. Invalid cookies are reported when you apply, and saving or deleting secrets, including those of removed accounts, no longer blocks the settings dialog. Logins still take effect immediately, and every provider uses the same login links and status texts.
- Opening the settings no longer enables Apply for OpenCode and Azure accounts. The OpenCode organization and the Azure document model chosen by default are no longer written to settings; only a choice you make is saved.
- Fix an exception reported to the IDE when an Ollama monthly reset could not be parsed and you switched accounts, removed one, or tested the proxy. The value is now rejected when you apply.
- Show MiniMax accounts without an active M Plan subscription instead of reporting "Session expired". A subscription key on Credits alone now shows `credits` in the status bar, and the popup says requests use your Credits. With the region on Auto, a failure from the region that accepts the key is no longer replaced by the other region's "invalid api key", and `subscription_quota` returns that region's response.
- Optionally sign in with MiniMax Code in the MiniMax settings to see your Credits balance, which MiniMax does not report to API keys: the status bar shows it for accounts without an M Plan subscription, and the popup lists purchased and free Credits. Without a subscription key, the login also reads your M Plan usage. The login only reads usage; refreshes are coordinated across IDEs because MiniMax revokes a login when a rotated refresh token is reused. `subscription_quota` then returns `subscription_key` and `minimax_code` segments.

## [1.27.3] - 2026-11-07

- Send Mistral-hosted models the reasoning levels they accept: Mistral Large 4 takes `low`, `medium`, and `high` instead of being sent `none`, which it rejects, GLM 5.3 and GLM 5.3 Flash take `low`, `high`, and `max`, and DeepSeek V4.1 Flash keeps `none`, `low`, `high`, and `max` instead of collapsing to `none`/`high`.

## [1.27.2] - 2026-11-06

- Kimi now identifies as Kimi Code CLI. The Python Kimi CLI it previously reported is archived, and Moonshot is retiring its installations.
- Claude usage-reset grants can show again: Claude marked them ineligible because the plugin reported an outdated Claude Code version.
- Add `gpt-6.1-terra` to the OpenAI/Codex models offered by the proxy.
- The GitHub Copilot proxy now reports current Copilot Chat and VS Code versions.

## [1.27.1] - 2026-11-03

- Fix "The slow operation may freeze UI" when logging out of OpenAI, Claude, or xAI/Grok in settings; the login is now removed from Password Safe in the background.
- Fix a `NullPointerException` in a tooltip after clicking "Use reset…" in the status bar popup. The popup now closes before the reset confirmation for OpenAI, Claude, and SuperGrok opens.

## [1.27.0] - 2026-11-03

- Optionally generate alt text for figures when converting a PDF to Markdown. Enable "Generate alt text with" in the conversion dialog, or pass `altTextProvider` to `subscription_document_to_markdown`, and each saved figure is described by that provider's vision model (one request per image; SVG figures are rasterized first). Failed descriptions keep the converter's alt text and are listed as warnings.

## [1.26.0] - 2026-10-29

- Fix Mistral's included API and Vibe allowances failing to load when the subscription page contains a long Next.js Flight chunk; the chunk is now scanned without a recursive regular expression that overflowed the stack.
- Keep Mistral's status bar on the usable allowance: when one monthly pool is used up, the other one takes over as soon as it has usage instead of staying pinned at 100%.
- Show Mistral's included monthly API allowance as `€1.23 / €12.75`, its prepaid credit balance, and whether pay-as-you-go can draw on those credits. Token, OCR, audio, connector, and text-to-speech totals move from the popup label into its hover text.

## [1.25.0] - 2026-10-27

- Opt in to JetBrains Marketplace's Error Handler, so uncaught exceptions in the plugin are reported to the plugin's Exceptions tab after the user consents (or automatically, if the IDE sends reports automatically).

## [1.24.2] - 2026-10-27

- Adapt FIM for Azure chat deployments through chat instead of listing them under "Native FIM". Every Azure deployment advertised the `/completions` route, so the FIM model picker listed GPT and Mistral chat deployments as native, and inline completions sent to them used `/completions`, which these deployments reject. Only deployments whose `properties.capabilities.completion` Azure reports as true now use native completions.

## [1.24.1] - 2026-10-26

- Fix Mistral OCR for PDFs over 1000 pages, which failed with "This document has 2136 pages, which is more than the maximum allowed of 1000". Local PDFs are now sent in requests of at most 30 pages and 50 MB, with page-based progress and cancellation between requests, and are no longer uploaded to your Mistral files. A document URL is still one request.
- Keep converting when the OCR service cannot process one page. Mistral OCR on Azure stopped a 2136-page manual with "Failed to process PDF file" (HTTP 500), and Mistral itself timed out on the same page. Mistral, Z.ai, Azure Mistral OCR, and Document Intelligence now retry a slice that fails on the service side page by page, then send the failing page once more as a rendered image. Other errors still stop the conversion.
- Convert long PDFs with Azure Document Intelligence in requests of at most 30 pages, so a long document no longer runs past the two-minute analysis limit.
- Keep PDF figures as SVG when they use gradients or patterns. Gradients in ICC-based or other color spaces, and gradients built from sampled functions (common in Office exports), failed with "SVG gradient does not support ICCBased" and fell back to PNG; they are now converted to SVG gradients. Fills SVG cannot express, such as tiling patterns ("Unsupported SVG paint: TilingPaint") and radial or mesh shadings, are embedded as images at the export DPI, while the rest of the figure stays vector.
- Save only what a figure shows. Each exported SVG used to contain its whole PDF page, clipped to the figure, so four figures on one page meant four copies of the page; shapes outside the figure are now left out and embedded pictures are cropped to their visible part at full resolution.
- Store a figure that repeats unchanged, such as a logo or header on many pages, once: figures whose exported file is byte-identical now link to the first copy, and the summary reports how many were reused.

## [1.24.0] - 2026-10-24

- Report quota and rate-limit errors that providers send inside an SSE stream instead of failing proxied requests with an uncaught "No completed response found in SSE stream" error. OpenAI-compatible `insufficient_quota` errors now reach the client with HTTP 429 (streaming clients get an `error` event), truncated streams return their partial output with `finish_reason: "length"`, and the exhausted proxy account is marked rate-limited.
- Use the reasoning levels each model actually accepts instead of the ChatGPT backend's limits, from OpenRouter's and LiteLLM's model data and live probes: for example GPT-6 takes `none`..`max` (Astra and 6.1 Sol no `none`), GPT-5.2–5.5 `none`..`xhigh`, GPT-5 `minimal`..`high`, Grok 4.6+ `low`..`xhigh`, and Muse Spark has no `none`. GitHub Copilot's per-model list (`capabilities.supports_reasoning_effort`) wins where it states levels, for chat, Responses, and `gh-auto` requests, and the ChatGPT backend's limits (mini models, Codex slugs, `minimal`) apply only to OpenAI/Codex, not to Copilot, Azure, or OpenCode.
- Move a `reasoning_effort` the model does not accept the way LiteLLM does: up to the next level it offers, or its strongest, and never onto `none`. `none` becomes the model's lowest level only where reasoning cannot be turned off.
- Fit `reasoning_effort` for OpenAI-compatible and LiteLLM connections: levels the endpoint reports (OpenRouter's `reasoning.supported_efforts` or LiteLLM's `reasoning_effort_levels` and `supports_*_reasoning_effort`) are used first, then known model families, then OpenRouter's public model list with models.dev as a fallback. The public lists load in the background and need no account.
- Advertise reasoning levels, so clients can offer the right choices: `/v1/model/info` carries LiteLLM's `supports_reasoning`, `reasoning_effort_levels`, and `supports_*_reasoning_effort`, and `/v1/models` carries OpenRouter's `reasoning` object with `mandatory` and `supported_efforts`. Models whose provider states no levels take their family's known levels (including Codex), so the list is not limited to providers that report them.
- Keep the `reasoning_effort` a client requests on Azure GPT-5/6 tool calls by sending them through the Responses API, because the chat route accepts tools only with reasoning turned off. Azure deployments are also fitted to the model they serve, read from `properties.model.name`, so a deployment named after a project gets its model's levels, and GPT models without `none` use the Responses API for tools too.
- Forward `reasoning_effort` to GitHub Copilot Gemini models, moved into the low/medium/high levels they accept, instead of always dropping it.
- Send OpenCode Gemini models a thinking level they accept. `reasoning_effort: minimal`, which Gemini 3.7/3.8 Flash, 3.1 Pro, and Gemini 4 reject, and `none` now use `low`; `xhigh` and `max` use `high` instead of the model's default. An effort the client sends now overrides the Console's default thinking level.
- Forward `reasoning_effort` to Mistral models whose model list reports reasoning, such as Mistral Small, Medium 3.5, and Large 4, instead of always dropping it: Mistral models switch reasoning on (`high`) or off (`none`), and GLM 5.3 offers `low`, `high`, and `max`. Mistral's thinking now reaches chat clients as `reasoning_content`, in normal and streamed answers, `reasoning_content` that clients send back is replayed as thinking, and answers with other content chunk lists pass through unchanged.
- Bridge reasoning for Anthropic-style models (OpenCode Claude, Qwen, and MiniMax on the Messages API): `reasoning_effort` becomes `output_config.effort` for Claude (`low` for `none`/`minimal`, since thinking cannot be disabled everywhere), Qwen is told to stop thinking for `none`, and MiniMax gets adaptive thinking for the requested level. Claude models older than 4.6 keep no effort because their API rejects it, and Sonnet 4.6 stops at `max`. The thinking these models return now reaches chat clients as `reasoning_content` instead of being dropped, in normal and streamed answers.
- Stop sending `reasoning_effort: none` to OpenCode's GLM-5.3 chat models. They are thinking-only and reject it with HTTP 400, so `none` now moves to `low`; DeepSeek, Kimi, and Ollama models accept every value and are sent unchanged.
- Run inline completions at the model's lowest reasoning level instead of sending an effort only for Grok and Codex models: a reasoning model now gets `none` when it accepts it and its weakest level otherwise, so thinking no longer consumes the completion budget. Models without reasoning still get no effort field.
- Describe the local proxy as what it is: an OpenAI- and LiteLLM-compatible API for your subscriptions, usable by any client or an app you are developing, not only by Junie and AI Assistant. The proxy settings page, plugin description, and README now say so.

## [1.23.0] - 2026-10-23

- Proxy Gemini models from OpenCode Go and Zen by bridging the Google generateContent API, including streaming, tool calls with thought signatures, vision/PDF parts, and Junie-compatible chat requests.
- Keep advertising OpenCode Zen and Go models after the Console changed its model configuration to overrides only: the proxy now reads the workspace's gateway model lists, removes models the Console disabled, and sends each model to its native Chat Completions, Responses, Anthropic Messages, or Google endpoint. The document and vision model pickers use the same list.
- Use free Claude limit resets from the quota popup: resets offered in claude.ai Settings > Usage, and the weekly session reset (`/limit-reset`) when you hit the 5-hour limit. A confirmation shows what each reset refills before it is used.
- Show when OpenCode Go is paused or its renewal payment failed, as the Console does. With "use balance" on and credit available, a reached Go limit is shown as billed to the balance and no longer makes the proxy skip the account.
- Let `supergrok_web_search` also search posts on X with `includeXPosts`, the X search tool Grok's own CLI uses.
- Edit images with OpenAI/Codex through `subscription_image_edit`, using the same image tool as image generation; the result is written to `targetFile` or a new file in the project.
- Ask MiniMax about images through the Token Plan's image understanding service, from `subscription_vision` and the settings' Test vision button. It is off until you select `coding-plan-vlm` as the vision model, and needs a local image file. The selection is saved with the account.
- Report why Mistral's subscription allowances are missing when the subscription page fails without an error message, instead of leaving the section out of the response.
- Fix Mistral text-to-speech, which failed with HTTP 400 because Voxtral 2 rejects the current preset voices: speech now uses Voxtral TTS 3 (`voxtral-mini-tts-3-0`, also advertised by the proxy). Speaker labels and audio URLs in Mistral transcription failed with HTTP 422; requests are now multipart and ask for the segment timestamps that speaker labels need.
- Fix speech output through the local proxy (`/v1/audio/speech`) for Mistral, MiniMax, and OpenAI/Codex, which failed with "Provide targetFile so the audio is written to disk" before reaching the provider. SuperGrok speech was not affected.
- Report SuperGrok's context window, output limit, and image input in the proxy's model info from xAI's model list.
- Read context lengths that OpenAI-compatible servers report as `max_context_length`, `context_length`, or `max_model_len`, and Mistral's tool and image support; Mistral models that cannot chat no longer appear.
- Read Ollama Cloud's tool and image support from its public model list, replacing a fixed list of models without tool calls, and hide models that cannot chat.
- Leave model prices, parallel tool calling, and prompt caching unset in the proxy's model info when a provider does not report them, instead of claiming free models without those features. After a failed model discovery, the proxy tries again after 30 seconds instead of showing no models for 5 minutes.
- Send Azure chat requests with tools to the Responses API for models that accept tools only there, such as GPT-6.1 Sol and GPT-6 Astra, and translate the answer back to chat. They rejected the chat route's `reasoning_effort: none` workaround.
- Name Codex plans the way Codex's /status does (for example Pro 100, Pro 500, Business Premium, Academic Researchers), and call the reserve pool Luna Reserve.
- Show MiniMax's video lane, the weekly boost of older Token Plans, and uncapped weekly windows as unlimited; lanes outside the plan stay hidden. Rejected keys reported with HTTP 200 stop the endpoint fallback, and China accounts try `api.minimax.cn` first.
- While a provider rate-limits usage reads (as Claude does), `subscription_quota` returns the last good reading marked stale, with the rate-limit error and when it was read, instead of the rate-limit error body.
- Close every provider's popup section with its extra usage and credit balance, under the same names ("Extra usage", "Credit balance: $12.35") for all providers. OpenCode showed its balance above the usage windows, and a negative balance now reads -$0.01 instead of $-0.01.
- Show SuperGrok's pay-as-you-go spend as extra usage in dollars (it showed the cap in cents), the prepaid credit balance, the auto top-up rule, and credit usage per product on hover. Missing totals add up the product shares instead of using the largest one.
- Show GitHub Copilot's additional budget as extra usage once included usage is used up, and keep individual accounts available for the proxy while that budget lasts. AI-credit usage is now read from the remaining amount, which Copilot reports even when its used-credits counter stays at 0.
- Show Ollama's purchased credit balance. Accounts with bought credits are no longer treated as out of quota when the monthly included credits run out, and plans without included credits show their balance instead of an error.
- Show Cursor's Grok Bot weekly allowance (or its trial), and on the combined plans (Plus, Premium, Super, Ultra) show the plan name, the weekly reset of the shared included pool, and the on-demand spend the usage summary reports as zero.
- Support international Kimi Code accounts (kimi.ai): choose the region before logging in, and quota, search, fetch, vision, and the proxy use that login's hosts.
- Read Kimi Code's current model list format (`limit.context`, input modalities), so the proxy advertises the live Kimi models again instead of the single fallback model, and no longer invents context or output limits.
- Read web pages with Kimi Code's fetch service through `subscription_web_fetch`.
- Show Kimi's monthly coding share and booster-wallet extra usage (monthly spend, cap, and balance).
- Show an exhausted Kimi 5-hour window when the usage ratio says 0% but Kimi's counter for the same window is used up, and read Kimi counters that report used rather than remaining requests.
- Recognize exhausted LiteLLM budgets, which LiteLLM 1.104 reports as HTTP 422 instead of 429: AI completion backs off as for a rate limit, and connection tests name the exhausted key budget.
- Use the Z.ai GLM Coding Plan endpoint for the proxy and the plan's hosted MCP servers for web search and page reading. The standard API and its REST search and reader bill the account balance even while plan quota remains. Proxy models come from the plan endpoint (GLM-5.3 and GLM-5.3-Flash when it lists none), and requests that turn GLM-5.3 thinking off get the lowest effort instead of an error.
- Show the Z.ai MCP tool limit's own reset time and monthly period, with calls per tool on hover.
- Show remaining Antigravity credits from the documented `agy /credits` report. Usage still shows when an account has no credits.
- Show whether OpenCode Go is on the Go or Go Plus plan in the quota popup and status bar tooltip, and when a canceled subscription ends.
- Show the Claude plan (such as Max 20x), credit pools outside the plan limits (such as the Claude Code and Cowork credit), the prepaid usage-credit balance, and whether usage credits are uncapped or blocked.
- Read Claude usage and limit resets with one request per refresh, and pause after a rate limit for as long as Claude asks (otherwise 5 minutes, doubling up to an hour), as Claude Code does. Weekly limits scoped to a surface, such as Cowork, are no longer dropped.
- When Claude rate limits the quota refresh, Claude settings show the rate-limit response, the last response before it, and how long ago the last successful update was.
- Fit the settings to small dialogs: each tab scrolls on its own, help text and status messages wrap instead of widening the page, and the account list makes room for the details on narrow screens.

## [1.22.0] - 2026-10-21

- Add named OpenAI-compatible API connections for Junie, AI Chat, and chat-adapted code completion, with independent endpoints and API keys in Password Safe. Models are discovered automatically or entered manually, and URLs and models can be tested before Apply; Cancel discards edits.
- Add LiteLLM gateways with model capability and pricing discovery, Responses support, and virtual-key budget tracking. Check key budgets before Apply and inspect full quota diagnostics with refresh and copy actions.
- Use opt-in image and native-PDF models on these connections, with vision, document, and AI completion tests against the current unsaved settings.
- Show a neutral indicator with connection details and local proxy status when only quota-less APIs are configured.
- Link proxy settings from every proxy-capable provider; provider checkboxes fill the available width and wrap when needed.
- Return complete provider quota responses through MCP, including unknown fields and new quota pools the UI does not display, even when the UI cannot parse the response shape. Redact credentials from MCP errors and quota exports.
- Keep unsaved fields and model choices while credentials load or accounts change, and keep credential saves, clears, and logouts tied to the clicked account.
- Close canceled AI completion requests immediately.

## [1.21.1] - 2026-10-14

- Allow Claude models from GitHub Copilot and OpenCode to provide inline code completion through their existing chat adapters.

## [1.21.0] - 2026-10-13

- Add native GitHub Copilot FIM through live completion-model discovery, editor-compatible device login, and automatically refreshed Copilot session tokens. Existing logins need to reconnect once for native FIM.
- Keep Copilot completion and chat quotas separate when selecting proxy accounts.
- Offer Copilot Auto chat as `gh-auto` alongside named models on paid plans and for Auto-only Student/Free accounts, using the same login as native FIM.
- Finish native Copilot streams immediately on completion or a stop sequence, and return promptly when a newer FIM request supersedes an older one.

## [1.20.1] - 2026-10-13

- Clarify that selecting `-` for a document model disables only that account's document conversion, and explain PDFBox's local text extraction.
- Improve quota popup settings accessibility and show clipped provider headings in full on hover.
- Use provider-aligned wording for Codex and SuperGrok usage-limit resets.
- Identify which monthly Mistral allowance is exhausted in the quota popup.
- Keep Ollama quota lines compact by moving dollar usage and allowance amounts into hover tooltips.
- Restore Z.ai quota tracking for credit-based plans while retaining token-based plans.
- Show Kimi's session, weekly, and monthly quotas on updated plans, and correctly report exhausted monthly limits.
- Show GitHub Copilot AI-credit usage with accurate reset timestamps while retaining legacy premium-request quotas.
- Correct MiniMax's used quota counts when the provider reports consumed instead of remaining usage.
- Use SuperGrok's current credit period for accurate quota reset dates.
- Show separate Cursor Models and Other Models quota pools without false exhaustion warnings from legacy counters.

## [1.20.0] - 2026-10-11

- Route AI completion automatically: native fill-in-the-middle models are called through their own infill endpoint and every other model through the chat adapter, so there is no adapter setting to configure anymore.
- Group the AI completion model picker into **Native FIM** and **Adapted via chat**, and explain models without native fill-in-the-middle support with a warning marker.

## [1.19.1] - 2026-10-09

- Fix DeepSeek native AI completion through Ollama returning HTTP 400 because of the provider's stop-sequence limit.
- Prevent Ollama native AI completions from repeating existing suffixes or leaking FIM control tokens.
- Use deterministic sampling and DeepSeek-native stop markers for Ollama DeepSeek AI completions unless a temperature is explicitly supplied.
- Flag incorrect or whitespace-only AI completion test results instead of reporting them as usable.

## [1.19.0] - 2026-10-09

- Ask Azure vision models about local images through MCP, with a separate opt-in model setting and Test vision button.
- Use native DeepSeek V4.1 Flash fill-in-the-middle completions through Ollama, now listed among native AI completion models.
- Give AI completion test samples and results more room to avoid scrollbars for short snippets.

## [1.18.1] - 2026-10-08

- Fix multi-account proxy handling so login renewals and usage limits stay associated with the account serving the request.
- Prevent outdated quota results from reappearing after an account is removed or its data is cleared.
- Apply settings without unnecessary reloads or overwriting newer quota information.
- Improve cancellation and cleanup for experimental Codex speech and MCP requests, including when a request fails.
- Prevent cancelled or older test runs from overwriting newer results in settings dialogs.
- Fix document and vision test buttons remaining disabled after model lists load or refresh.
- Make Azure document conversion easier to turn off by placing `-` at the top of the model list, and simplify OpenAI/Codex and SuperGrok device-login instructions.
- Improve request and file-upload handling on newer IntelliJ versions while retaining IntelliJ 2026.1 support.

## [1.18.0] - 2026-10-08

- Add device-code login for OpenAI/Codex and SuperGrok, with copyable URL/code, cancellation and expiration handling, without a local browser or callback port.
- Accept Codex personal access tokens (`at-…`) for ChatGPT Business/Enterprise workspaces, validate them before Password Safe storage, and request replacement instead of trying to refresh rejected tokens.
- Keep GitHub, Kimi and OpenCode device authorization running when opening the browser fails, so the displayed URL/code can be used on another device.
- Fix PDF-to-SVG figure export with embedded images in IntelliJ by avoiding Batik's cross-classloader image-writer registry.
- Preserve original raster resolution inside exported SVG figures instead of embedding downscaled 72 DPI images, keeping diagrams and QR codes sharp when zoomed.
- PDF conversion warnings summarize saved and failed images and the PNG/provider fallbacks actually used. Expand Details for per-image diagnostics and stack traces. Malformed provider images are omitted with a warning without discarding the converted text.

## [1.17.4] - 2026-10-08

- Codex and SuperGrok Reset links list every available token's expiration on hover, with relative time remaining or an explicit unknown date. Codex reset details now decode the provider's `id` field and exclude non-available credits.
- OpenAI/Codex speech recognition uses ChatGPT's `/backend-api/transcribe` endpoint for MCP and proxy uploads, fixing HTTP 404 from the incorrect `/codex/audio/transcriptions` route. Text-to-speech remains a separate upstream capability.
- Add opt-in experimental Codex realtime speech with `gpt-live-1-codex`, WAV output and marin/cedar voices through MCP and the media proxy. The conversational renderer may paraphrase and requires voice-session access; denial is reported without creating an audio file or switching accounts. Legacy speech-route 404 errors now explain the experimental option.

## [1.17.3] - 2026-10-07

- Ollama quota uses the new balance API: monthly included usage shows used dollars, allowance, and the exact billing reset, matching the website. Legacy session/weekly plans use the returned remaining percentages and reset times; usage-history totals are not mistaken for subscription quota.

## [1.17.2] - 2026-10-07

- PDF figure export no longer falls back to PNG merely because a page declares a transparency group. Unsupported blend modes, soft masks, and nested form groups still use raster fallback.
- PDF-to-Markdown refreshes the output directory recursively before opening the result, so generated figures appear in IntelliJ's Project view immediately.

## [1.17.1] - 2026-09-29

- OpenAI/Codex proxy advertises `gpt-6.1-sol`

## [1.17.0] - 2026-09-28

- Copilot proxy tests bind OS-assigned ports directly, avoiding collisions between port discovery and server startup.
- Ollama's vision picker checks each cloud model's declared capabilities and excludes text-only models. Saved selections survive discovery outages.
- OpenCode's vision picker groups models under **Declared vision support** and **Unverified vision support**, so models with incomplete capability metadata can be selected and checked with **Test vision**.
- The accounts pane starts at its compact preferred width and keeps its width when settings are resized, giving extra space to configuration. The divider remains draggable; initial layout no longer falls back to a 50/50 split.
- Provider connection forms reserve space for horizontal scrollbars so the bottom help text stays fully visible in narrow settings panes.
- Mistral reads the separate included API/Studio and Vibe Code allowances from the subscription page. Both show percentage, used amount, allowance and monthly reset; the status bar uses the higher percentage instead of showing Vibe's 0% while API credits are nearly exhausted.
- Mistral's quota popup names the two included allowances **Monthly API limit** and **Monthly Mistral Vibe limit**, so the reset period is explicit. The transient per-minute token and request rate-limit rows are no longer listed.
- Mistral's API activity summary no longer shows the ambiguous text-to-speech character count or the minor connector-call count.
- Azure's document-model dropdown lists specialized models first under **Documents & text recognition**, followed by **General-purpose AI models**, using native labeled group separators. Model names no longer carry the misleading **Native PDF** prefix. A contextual hint explains PDF support, discovered embedding models are excluded, and **Off** appears at the end.
- Mistral shows La Plateforme API activity in the quota popup: an **API usage (month)** block with usage cost (each billing event joined against the price list Mistral returns) plus token, OCR-page, and audio totals. Included subscription allowances have separate percentage bars. When allowance data is unavailable and Vibe usage is 0%, the status bar falls back to API usage cost. The admin billing endpoint recovered from its earlier HTTP 500; the popup reads it directly.
- New MCP tool `subscription_vision`: hands an image plus a prompt to a vision-capable subscription model and returns `{provider, model, content}`, so non-vision models (for example GLM on Mistral) can still extract information from images. Providers: OpenAI/Codex, SuperGrok/xAI, Mistral chat, Z.ai GLM chat, GitHub Copilot, OpenCode Zen/Go, Ollama Cloud, and Kimi. Images come from `imageUrl` or a local file (Copilot and OpenCode need a local file); answers are never base64.
- The **Test vision** button sends only the plugin icon, without the sample document text and table. Mistral's vision picker lists the chat models that report image input instead of naming Pixtral, and a failed vision request shows the upstream message instead of a generic failure.
- **Test document** and **Test vision** stay disabled while their model picker is on `-`, so nothing runs before a model is chosen.
- The proxy **Subscription model** list starts with `-` that turns FIM off; the separate **Enable FIM** checkbox is gone, so `-` is the only on/off switch. Native FIM models are grouped under **FIM models**, general chat models under **General-purpose AI models**, with native labeled separators in IntelliJ's popup; a group with no models shows no heading. **Test AI Completion** stays disabled while no model is selected.
- The **MCP tools & local proxy** account dropdown is wider, so login names no longer truncate to an ellipsis.
- Vision is opt-in and separate from the document model. Every provider's new **Vision model** settings row starts on `-` (off), and the tool reports that vision is off until a model is chosen. A vision model does not need PDF support, and the document model keeps its existing PDF/OCR-first behavior; the two selections never feed each other. GitHub, Mistral, and Ollama filter discovery by declared image capability; OpenCode groups declared and unverified models separately; Z.ai and Kimi list their discovered models; OpenAI uses the curated Codex list and SuperGrok its live model list.
- The **Vision model** rows have a **Test vision** button, mirroring Test document: it renders the plugin icon as a PNG, asks the selected model to describe it, and shows the answer with request latency; the run can be aborted and retried.
- `subscription_tools_status` reports `vision_available` per account, which is false while vision is off for that account.

## [1.16.0] - 2026-09-26

- Settings quota responses wrap to the panel width. Compact provider JSON is shown indented, so a long line no longer adds a horizontal scrollbar. A provider form that is wider than the pane scrolls sideways instead of clipping the right edge.
- Mistral quota refresh no longer fails when the admin billing page returns HTTP 500. Monthly usage still comes from the console usage report.
- PDF-to-Markdown can use local Apache PDFBox text extraction from the MCP tool (`PDFBOX`) and the PDF right-click action. It needs no subscription. It does not OCR scans, rebuild tables, or export figures, and the dialog warns about that.
- Document conversion can use a model chosen in settings. Mistral and Z.ai list OCR models from the provider, filtered by prefix, not a pinned version catalog. OpenAI, SuperGrok, GitHub Copilot, and OpenCode list vision or native PDF models from the live provider when it reports PDF support, otherwise every discovered model. A warning icon explains that a document or OCR model is the better choice (Mistral, Z.ai, or a company model such as Azure).
- Each document-model list includes `-` to turn conversion off for that provider. OpenAI, SuperGrok, GitHub Copilot, and OpenCode start on `-`, so local conversion without an LLM stays available until a model is chosen. That local option is PDFBox, which only reads text already in the file. Mistral and Z.ai still default to an OCR model. A saved choice is kept.
- Azure document conversion picks the newest Mistral OCR deployment from the first model list. If that list has no document model, conversion stays off (`-`). A saved choice is kept until the resource changes. Other deployments can be chosen as native PDF and are not auto-selected. Those vision rows, including Cohere Parse, are listed first, above a divider, with a warning that a deployed document or OCR model such as Mistral usually does better. Document Intelligence does not show that warning. A passed model can be a deployment name, `cohere:<deployment>`, `native:<deployment>`, or `prebuilt-layout`.
- Settings document rows have a Test document button. The result window opens immediately, shows that the test is running, and can be aborted or retried. Retry stays off while that request is running. When the request finishes, the window shows how long it took. It builds a landscape page with the plugin logo, one hello line, and a small table, and shows that page as the input next to the returned markdown.
- Proxy tab Test AI Completion opens the result window immediately, shows that the test is running, and can be aborted or retried. Retry stays off while that request is running.
- MCP tool `subscription_svg_to_png` rasterizes a local SVG to PNG. It needs no subscription.

## [1.15.11] - 2026-09-25

- Z.ai OCR splits local PDFs into requests of at most 30 pages and 50 MB, then joins the markdown in page order. A document URL is still one request. Cancellation takes effect between requests.
- Cohere Parse converts every selected PDF page instead of stopping at 20. Each page is still its own image request; cancellation takes effect between pages.
- Fixed a flaky request-log retention test that failed when startup pruning deleted files during cleanup.
- PDF-to-Markdown conversion can export figures from the original PDF as SVG (preferred) or PNG at selectable DPI, with configurable padding. Native OCR coordinates from Mistral, Z.ai, Azure Mistral, Cohere Parse, and Document Intelligence locate figures without an extra vision request.
- Added figure format, PNG resolution, and padding options to the PDF dialog and document-to-Markdown MCP tool. Unsupported SVG features fall back to PNG; missing or invalid PDF coordinates fall back to provider images, with visible warnings.
- SVG export preserves text outlines and supported linear/stitched RGB gradients. OCR figures share isolated, collision-safe output folders; Markdown remains one combined document.

## [1.15.10] - 2026-09-25

- Azure Mistral OCR/Document AI now converts long PDFs automatically in requests of at most 30 pages and combines all pages into one Markdown document, with page-based progress and cancellation between requests in the PDF action.
- Mistral/Azure OCR saves images in a unique folder per conversion, uses page-specific filenames, and rewrites Markdown links. Failed or cancelled conversions preserve existing output and clean up partial files.
- Request-log cleanup snapshots file timestamps before sorting, preventing comparator failures when concurrent cleanup runs delete files.

## [1.15.9] - 2026-09-24

- Fixed the PDF conversion path test on Linux and updated CI actions to Node.js 24 versions.
- PDF conversion dialogs now open at a content-aware width, keep dropdown and browse buttons visible, and constrain long filenames instead of letting them push controls outside the window.

## [1.15.8] - 2026-09-24

- Added opt-in Azure PDF/image-to-Markdown conversion through Mistral OCR/Document AI and Cohere Parse deployments or Document Intelligence `prebuilt-layout`. Cohere renders PDF pages locally for its image-only endpoint; Markdown and detected figures can be saved to files.
- Added a PDF right-click conversion action with a provider, image-extraction, and output-file dialog. It prefills the preferred configured provider and a Markdown file beside the PDF, opens the result, and includes a light/dark action icon.
- The document-to-Markdown MCP tool recommends Mistral OCR first, then Azure or Z.ai OCR, before OpenAI/Codex or SuperGrok vision.

## [1.15.7] - 2026-09-24

- Azure popup groups deployments by resource and region and lists distinct model names in regular weight underneath each resource.

## [1.15.6] - 2026-09-24

- Azure popup shows subscription, user, and each discovered deployment's resource and region without listing regional allocation quotas or deployment capacity. Only observed live rate limits show usage percentages.
- Quota popup stays one column wide and scrolls vertically when provider details exceed the available screen height.

## [1.15.5] - 2026-09-24

- OpenCode proxy sends `x-opencode-session` on inference requests. Go rejects calls that omit it. An incoming session id or `prompt_cache_key` is kept; otherwise the proxy sends a stable hash of the first message.

## [1.15.4] - 2026-09-24

- OpenCode proxy reads both Console providers. `opencode` is `oc-zen-` (`/inference/…`). `opencode-go` is `oc-go-` and keeps that provider's own `/inference/go/…` URL and API package. An old `oc-` id prefers Go when the Go provider lists the model.
- FIM chat adapter shows a cursor preview and tells the model not to repeat the suffix. DeepSeek V4 FIM requests send `reasoning_effort=none` so thinking does not consume the completion budget.

## [1.15.3] - 2026-09-23

- FIM chat adapter sends `reasoning_effort=none` for Codex `gpt-6-sol` and `gpt-6-luna`. The ChatGPT backend accepts that and spends no reasoning tokens. Astra and older Codex models stay on `low`; Astra rejects `none`.
- Quota refresh icon spins with its arrowheads instead of against them.

## [1.15.2] - 2026-09-23

- GitHub Copilot chat again forwards models ChatGPT retired but Copilot still serves (`gpt-5.4`, `gpt-5.4-mini`, `gpt-5.3-codex`, and the rest of that blocklist). OpenAI/Codex still refuses those slugs locally.

## [1.15.1] - 2026-09-23

- OpenAI/Codex proxy advertises `gpt-6-sol` and `gpt-6-luna` (Codex UI list, priorities 2 and 3). Default advertised model stays `gpt-6-astra`.
- OpenAI/Codex proxy clamps `gpt-6-luna` `ultra` to `max` and hops its usage limits to `gpt-reserve`, same as `gpt-5.6-luna`.
- OpenAI/Codex proxy no longer forwards ChatGPT-rejected models (`gpt-5.4`, `gpt-5.4-mini`, `gpt-5.2`, `gpt-5.3-codex`, `gpt-5.5-pro`). `gpt-5.6-*`, `gpt-5.5`, and `gpt-reserve` still work.
- GitHub Copilot Junie chat bridges responses-only Grok models, drops `stop` for `gpt-5-mini` and `kimi-k2.7-code`, and omits `reasoning_effort` for Gemini and `kimi-k2.7-code`. Gemini tool calls also get extra output budget so default thinking does not consume Junie's `max_tokens` before an answer.
- Azure GPT 5/6 chat tool calls now use the required `reasoning_effort: none`; Azure rejects tools with requested chat reasoning (and with GPT-6's default reasoning). Requests without tools retain their requested reasoning effort.
- Azure Mistral chat drops Junie's unsupported `user` field while preserving its supported `seed` and other request fields.
- Azure proxy lists chat-capable deployments for Junie and adapts GPT 5/6 and Mistral chat token limits to their upstream APIs. Unsupported GPT 5/6 sampling and stop fields no longer break Junie-style requests.

## [1.15.0] - 2026-09-23

- Added one Azure OpenAI entry that uses the signed-in Azure CLI identity. It can pin a subscription and resource. Quota calls that need extra roles are skipped instead of failing the entry, so the local proxy and any usage the token can read still work. Discovery follows the selected endpoint and lists ARM deployments. Regional quota lines show current usage. Deployment scale is shown as allocated capacity units or PTUs, not as usage. A failed optional lookup does not hide the rest. The proxy keeps that entry, endpoint, and deployment through concurrent calls and token retries, and does not send `api-version` on `/v1` paths. CLI login changes apply on the next token request. Unknown deployments require the `az-` prefix. Last quota response keeps the Azure CLI and ARM JSON, grouped by call.
- Temporary token-refresh and quota failures now keep the last quota visible instead of looking like a logout. Claude settings distinguish retained logins from reconnect-required states and allow reconnecting directly. Still-valid access tokens remain usable after an early refresh fails; expired or rejected tokens are never reused.
- Coordinated OAuth refreshes across IDEs sharing a login. Delayed refreshes can no longer overwrite a newer login or restore credentials after logout, and queued Password Safe writes no longer cause another IDE to reuse a rotated token.

## [1.14.0] - 2026-09-22

- Added a shared quota refresh action beside Copy in every provider's Last quota response header. Its arrows spin while the request is running, then briefly show a checkmark on success or an X on failure.
- Refined Antigravity UI with a Detect button, an explicitly labeled Google documentation link, gray explanatory text, connection-status dots, and shorter weekly labels.
- Added quota-only Antigravity support through the official AGY CLI JSON usage report (1.1.11+), including model-group windows, reset times, and MCP quota export. Antigravity is the sole exception to plugin-managed authentication: it uses the current CLI login, with one entry and optional executable path.
- OpenCode now uses one cookie-free Console device login for Go quotas, prepaid Zen balance, and the local Zen proxy, with automatic token refresh and organization selection. Console JSON APIs replace broken legacy page/RPC discovery; the proxy follows Console model URLs and headers with chat adapters for Responses and Anthropic Messages. Existing cookie- or API-key-based OpenCode connections need to sign in again.
- OpenCode quota parsing preserves readable usage windows and balance when another section changes or fails, and reports partial-data warnings without hiding the remaining information.

## [1.13.6] - 2026-09-21

- Ollama monthly reset accepts a paste of the ollama.com/settings page. The Monthly usage Resets `data-time` is stored; other timestamps on the page are ignored.

## [1.13.5] - 2026-09-21

- Streamable HTTP MCP URL sync writes IntelliJ's `/stream` endpoint (or `getServerStreamUrl` when the IDE exposes it), not `/mcp`.

## [1.13.4] - 2026-09-19

- Quota refresh again runs providers in parallel on virtual threads, without blocking the IDE app pool.

## [1.13.3] - 2026-09-19

- Ollama monthly credit plans accept an optional reset time in settings (ISO-8601 UTC from ollama.com/settings `data-time`). One stamp is enough; the same day and clock repeat each calendar month. `/api/usage` still has no anniversary field.
- Copilot Claude image fetch no longer follows redirects to private or metadata addresses.
- Kimi quota and web-search 401 refresh is single-flight, matching the proxy.
- The Proxy settings timer no longer rescan the IDE options directory every two seconds.
- FIM streaming sanitizer holds 64 characters before overlap stripping, so a long suffix echo cannot drop the insertion.
- FIM `prompt: null` is treated as empty, and non-JSON chat bodies are not inserted as ghost text.
- Native FIM stream errors no longer try to write a second HTTP response after headers are committed.
- LiteLLM retries wait with a cancellable delay instead of blocking the IO pool.
- Codex reserve-hop reads at most 64 KB of an error body.
- MCP image, audio, and video `targetFile` paths must stay inside the project directory.
- OpenCode quota rediscovers the Go function id after a 404.
- Z.ai video poll fails fast on HTTP errors instead of waiting out the timeout.
- Codex reset-credit counts follow the dedicated credits endpoint when it returns 2xx.
- YAML/TOML MCP URL sync keeps CRLF line endings.
- Standalone proxy login writes a random local bearer key instead of a well-known default.

## [1.13.2] - 2026-09-14

- The leftover CLI OpenAI proxy no longer reads or writes Codex or ChatGPT-local `auth.json` files. Pass `--oauth-file` with a file this plugin owns.
- Copilot (and other transformed SSE) proxy streams keep blank event separators so clients can split chunks.
- Last-used status shows the remaining default account after that login is removed, instead of a blank bar.
- Kimi proxy 401 refresh is single-flight, so parallel calls cannot burn a rotated refresh token.
- Local proxy 429s mark that account rate-limited so failover can pick the next login without waiting for a quota refresh.
- MCP image, audio, video, and OCR account failover uses that operation’s quota pool instead of the web-search pool.
- OpenCode Go `$R[0]=null` is treated as empty usage so billing balance can still show.
- MCP URL sync can update JSONC files that use `//` or `/* */` comments.
- MiniMax Auto on proxy media tries the global endpoint then China, like MCP search.
- Browser login failure pages escape provider error text.
- Proxy model lists keep the last good catalog when a live `/models` refresh fails.
- Native FIM `stream:true` (adapter off) returns OpenAI text-completion SSE when upstream JSON is non-streaming.
- Canceling GitHub or Kimi device login no longer saves a token that arrived after cancel.
- The local proxy does not start again after the plugin service is disposed.
- Clearing a provider key fails visibly if Password Safe cannot drop it, instead of looking logged out while the secret remains.
- Local proxy honors LiteLLM `drop_params` on chat completions, so Junie CLI extras (`user`, `seed`, `thinking`) are not forwarded to strict providers such as Mistral.
- Mistral chat proxy omits `reasoning_effort`.

## [1.13.1] - 2026-09-14

- FIM chat adapter treats comments quote-aware, strips only a repeated marker/indent on the current line, and no longer eats string syllables, call closers, Markdown/XML, or same-line operators.
- FIM chat adapter keeps a one-shot `[system, user]` (no growing conversation) and sends a stable `prompt_cache_key`. SuperGrok maps that to `x-grok-conv-id` so prefix cache can stick.
- FIM chat adapter sends `reasoning_effort=low` only for Grok/Codex reasoning models. Mistral and non-reasoning Grok ids omit it.
- FIM defaults: 28s timeout (under AI Completion’s 30s), 4096 max output tokens, ~4k-token prompt budget.

## [1.13.0] - 2026-09-13

- MiniMax quota now reads Token Plan `/v1/token_plan/remains` (5-hour and weekly windows). When the API leaves counts at 0, remaining percent is used. Legacy `coding_plan/remains` still works. Settings ask for a Subscription key, not a pay-as-you-go API key.
- `subscription_tools_status` can take an optional capability/model and reports cached quota freshness, the limiting pool, reset time, and whether that operation is exhausted. Failover can follow the same operation-specific pools.
- MCP `subscription_web_fetch` reads a page through Ollama `/api/web_fetch` or Z.ai `/paas/v4/reader` and returns provider JSON. Images are not requested.
- Local proxy exposes OpenAI media routes `/v1/images/generations`, `/v1/audio/speech`, and `/v1/audio/transcriptions`. Images return a URL (no `b64_json`). Speech is binary. SuperGrok covers all three; MiniMax and Z.ai cover images; speech and transcription also use Mistral, MiniMax, Z.ai (STT), and OpenAI/Codex when those accounts are configured. `/v1/models` lists working media ids (for example `sg-grok-imagine-image`, MiniMax/Z.ai image, Mistral Voxtral, Codex TTS/STT). Mistral TTS/STT ids are no longer advertised as chat models.
- MiniMax speech-to-text uses `POST /v1/speech_to_text` (`asr-1.0`) with a local file. Diarization requests `verbose_json`.
- SuperGrok image edits use xAI JSON `POST /v1/images/edits` (not OpenAI multipart). Masks are rejected. MiniMax image-to-image is not treated as screenshot editing.
- `/v1/model/info` reports `fim_mode` (`native` / `adapter` / `none`) for the selected FIM model and the `qwen2.5-coder` alias. Mistral Codestral/`*fim*` models advertise native `/v1/fim/completions`.
- Local proxy `/v1/usage` counts prompt/completion tokens from chat, responses, and completions JSON.

## [1.12.2] - 2026-09-13

- Proxy tab FIM adapter checkbox is now **Adapt model for FIM**. It explains that the option converts FIM calls into chat requests a chat model can understand.
- AI Completion model comment explains why the id is fixed as `qwen2.5-coder`: IntelliJ autodetects how to talk to the model from that name, which keeps FIM on and avoids a wrong prompt schema.

## [1.12.1] - 2026-09-12

- Proxy tab wording talks about Junie, AI Assistant, and editor completions. The FIM toggle names both fill-in-middle and the editor use case. The chat-FIM adapter explains that most models do not support FIM.
- FIM `/v1/completions` is on when the proxy is on. Ghost text still needs AI Completion pointed at this proxy.

## [1.12.0] - 2026-09-12

- Local proxy can expose `POST /v1/completions` as a FIM adapter for JetBrains AI Completion. Off by default. Pick one completion model on the Proxy tab and use the stable id `qwen2.5-coder` in the IDE (JetBrains Auto maps that name to `(fim) Qwen`) so switching models does not require reconfiguring AI Assistant. Chat models go through an optional FIM-to-chat adapter; native `/v1/completions` pass-through is available when the adapter is off. Test FIM shows the sample hole, the insert, and the assembled snippet. Best-effort AI Completion setup check.
- Proxy tab links into JetBrains AI Assistant: Providers & API keys, and AI Completion.

## [1.11.7] - 2026-09-09

- MCP tools that take a project-relative `localFile` or `targetFile` (document-to-markdown, image, audio, video) now resolve that path in the project of the MCP call, like IntelliJ’s built-in file tools. They no longer pick the first open project in the IDE.
- Mistral document-to-markdown always writes `<name>.md` beside a local source when `outputFile` is omitted. `includeImages` only controls whether extracted pictures are saved, not whether markdown is written.
- Mistral OCR no longer requests unused paragraph bounding boxes, so the conversion response stays smaller.

## [1.11.6] - 2026-09-07

- Codex popup no longer shows “Assigned credits: Depleted” when `credits.has_credits` is false but `spend_control` still has remaining assigned credits (for example Business Prolite 3.14 / 10).

## [1.11.5] - 2026-09-06

- OpenAI/Codex proxy hops `usage_limit_reached` to `gpt-reserve` only for Luna (`gpt-5.6-luna*`). Higher-tier models stay on the original error.

## [1.11.4] - 2026-09-06

- OpenAI/Codex proxy lists base model ids only (`gpt-6-astra`, `gpt-5.6-*`, `gpt-reserve`, `gpt-5.5`). Reasoning-tier name aliases are gone; clients send `reasoning_effort`.
- On Codex `usage_limit_reached`, the proxy retries once as `gpt-reserve` (Luna Reserve) and echoes the original model. Codex is not treated as exhausted while GPT Reserve still has room.

## [1.11.3] - 2026-09-06

- OpenAI/Codex proxy advertises `gpt-6-astra` (Codex UI list, priority 1) with `low`/`medium`/`high`/`xhigh`/`max`/`ultra` reasoning tiers. Default advertised model is Astra.

## [1.11.2] - 2026-09-03

- Ollama monthly credit-plan no longer guesses a reset time. `/api/usage` has no subscription-anniversary stamp, so the bar shows percent and the 30-day window length until the API includes a real reset.

## [1.11.1] - 2026-09-03

- Ollama Cloud credit plans (`limits.monthly`) parse as a monthly usage window. Legacy session/weekly limits still work. Countdown uses `activity.period.ending_at`; `starting_at` is the period start.

## [1.11.0] - 2026-09-02

- OpenAI/Codex and SuperGrok document-to-markdown can extract embedded figures. For a local PDF with `includeImages=true`, the vision model emits a normalized bounding box per figure and the plugin renders that exact page region (via bundled PDFBox) to `image-p<page>-<index>.png`. When an image file is not written, the alt text becomes a `**Figure.**` caption instead of a dangling image link. Coordinates are model-estimated and can be imprecise; crops never fall back to a whole page. Extraction stays optional via `includeImages`.
- Codex/SuperGrok document-to-markdown accept 1-based `pageFrom`/`pageTo` on local PDFs so an agent can convert a large file in slices. Results include `page_count`. Overflow still fails that slice; there is no automatic chunking.
- PDFBox for document figure crops is 3.0.8, with JPEG2000 and JBIG2 ImageIO plugins (jbig2-imageio 3.0.5). Those readers are registered on the plugin classloader. A page that cannot be rasterized skips that crop instead of failing the whole conversion.
- OpenAI/Codex MCP document-to-markdown defaults to `gpt-5.6-sol`. Web search and image generation default to `gpt-5.6-luna`.
- SuperGrok document-to-markdown defaults to `grok-4.6`. Web search defaults to `grok-4.3`.

## [1.10.5] - 2026-08-31

- Codex speech-to-text streams local audio uploads through a BodyPublisher instead of buffering the whole file.
- Mistral image generation writes a unique `image-<uuid>.png` when `targetFile` is omitted.
- Mistral TTS reference audio is rejected above the 1 GB inline limit.
- MCP video generation can download the result to `targetFile` instead of only returning a URL.

## [1.10.4] - 2026-08-31

- MCP text-to-speech writes a unique `speech-<uuid>` file when `targetFile` is omitted, so parallel generations do not overwrite each other.
- MCP document-to-markdown does not request or return embedded image base64 unless it is writing markdown and images to disk.
- Mistral, SuperGrok, and Z.ai speech-to-text stream local audio uploads instead of loading the whole file into memory.

## [1.10.3] - 2026-08-31

- MCP image generation never returns base64. SuperGrok always requests a download URL and fetches it when writing `targetFile`. OpenAI/Codex has no image URL and writes a unique `image-<uuid>.png` in the project when `targetFile` is omitted.
- MCP document-to-markdown streams Mistral and SuperGrok file uploads. OpenAI/Codex and Z.ai still inline local files and reject anything over 1 GB.
- Ollama MCP quota JSON keeps the provider usage payload and adds computed `resets_at.session` / `resets_at.weekly` at the root.

## [1.10.2] - 2026-08-28

- Settings account list icons stay 16px when OpenAI/Codex or OpenCode is added. Those logos were 300px and were drawn at full size.

## [1.10.1] - 2026-08-27

- Mistral Tokens/min and Requests/min stay visible when a refresh gets monthly usage but misses the per-minute headers.

## [1.10.0] - 2026-08-27

- Provider settings is now an account list. Add or remove logins, including more than one of the same type. Each account has its own name, credentials, and quota. Names appear in settings, the popup, and the status-bar tooltip only when that type has two or more logins. Add, remove, default, standby, host/region, and OpenCode workspace edits wait until you Apply; Cancel drops unapplied changes.
- When a type has two or more logins, pick which account MCP tools and the local proxy use first, and whether the others are tried if that quota is exhausted. Routing is one header line on that account’s settings page. Codex and SuperGrok reset redeem stays on that account.
- MCP `subscription_quota` accepts an optional account name. `subscription_tools_status` lists each account and which of its tools are configured. Unpinned spend tools and the local proxy use the Default account for that type, then standby logins when that quota is exhausted.
- The quota popup shows one block per account. Status-bar Last used, GitHub enterprise host, MiniMax region, and reset redeem follow the account that was used. Last used looks at every login’s timestamp, not only the first account of a type.
- Local proxy and Codex MCP refresh the login that owned the rejected token, instead of resolving again after a 401.
- SuperGrok and Codex banked reset tokens show when that token expires.
- Quota percents accept integers, decimals, and numeric strings from every provider, including OpenCode Go values such as `15.2`.

## [1.9.1] - 2026-08-26

- Codex plan names are shown as title case with `self_serve` stripped, so `self_serve_business_prolite` appears as Business Prolite.

## [1.9.0] - 2026-08-24

- SuperGrok quota popup can show and redeem a weekly usage reset when grok.com reports one, with confirmation before consuming it.

## [1.8.1] - 2026-08-19
- Settings → Subscription Usage now uses a vertical provider list with search, status dots, and a detail pane, so more providers no longer widen the window. Drag or Alt+Up/Down still sets popup and indicator order. Last quota response can be copied. An eye toggle shows whether a provider is in the quota popup. Logged-out providers stay gray; a yellow dot means configured but the last refresh failed, with the reason shown next to the name.

## [1.8.0] - 2026-08-19
- Added Mistral. Paste an `admin.mistral.ai` session cookie (`ory_session_*` plus `csrftoken`) for monthly billing and Vibe usage, and a Mistral API key for per-minute token and request limits, MCP tools, and the local proxy. Per-minute usage is shown as a percent only (no reset countdown). Settings and MCP quota JSON show session usage and API-key rate limits together.
- More subscription MCP tools, using the logins and keys you already have:
  - Web search — Mistral Conversations, plus the existing OpenAI/Codex, SuperGrok, Kimi, Z.ai, MiniMax, and Ollama tools.
  - Images — OpenAI/Codex, SuperGrok, Mistral, Z.ai, and MiniMax.
  - Video — SuperGrok and Z.ai.
  - Voice — speech-to-text and text-to-speech on OpenAI/Codex, SuperGrok, and Mistral; speech-to-text on Z.ai; text-to-speech on MiniMax.
  - Documents — convert a PDF or image to markdown. Mistral and Z.ai also write extracted images next to the markdown; OpenAI/Codex and SuperGrok return markdown only.
- Mistral can be exposed through the local OpenAI-compatible proxy.
- The quota popup groups providers that share the same update time instead of repeating “just now” for each icon.

## [1.7.9] - 2026-08-16
- Status bar quota tooltip now uses the same short wording for every provider: subscription, plan when known, used percent with window kind, and time until reset.

## [1.7.8] - 2026-08-11
- Claude refresh failures no longer delete the stored login. The plugin adopts newer tokens shared by another IDE and keeps rotated tokens authoritative while retrying failed Password Safe writes.
- Fixed Claude refresh retries so ambiguous connection drops and 5xx responses do not immediately resend a refresh token Anthropic may already have rotated. Only failures known to happen before the request is sent are retried.

## [1.7.7] - 2026-08-10
- Ollama Cloud now shows a real countdown for session and weekly limits. When the usage API omits reset times, the plugin uses the global schedule (5-hour session grid and Monday 00:00 UTC weekly).
- Dropped old settings/cache compatibility shims. Outdated cached quota snapshots are ignored until the next successful refresh instead of being force-decoded.

## [1.7.6] - 2026-08-09
- "Last used" status bar source correctly switches to OpenCode (and other providers) after real usage, instead of staying stuck on OpenAI at 0%. Provider selection now uses one shared id everywhere (`opencode`, `openai`, …) so enum names can no longer be confused with storage keys. The last active provider is kept across IDE restarts (it was already saved, but the id mismatch made the status bar ignore it and fall back to OpenAI).

## [1.7.5] - 2026-08-08
- "Last used" status bar source now tracks slow usage growth and per-limit changes correctly. It no longer stays stuck on an old provider when another subscription is being used (for example OpenCode Go, Ollama, or SuperGrok while Codex is maxed out).

## [1.7.4] - 2026-08-06
- Ollama Cloud MCP `subscription_quota` now returns the provider usage JSON directly, like the other providers, instead of a plugin-shaped copy.

## [1.7.3] - 2026-08-06
- Ollama Cloud no longer shows “unknown” for the time left on session/weekly usage. The official usage API does not send a reset timestamp yet, so the plugin shows the known window length (5h / 7d) instead until a real countdown is available.
- Ollama Cloud no longer shows a plan name. The usage API does not include one, and the plugin no longer guesses.

## [1.7.2] - 2026-08-02
- Running two JetBrains IDEs no longer costs you a browser login (Claude, OpenAI/Codex, SuperGrok). Both IDEs share the same password storage and refresh the same login, and the IDE that lost the race used to throw the login away; it now notices the newer login and keeps using it.
- A connection that drops while a login is being refreshed no longer costs you that login either. The refresh is now only repeated when it never reached the provider, because repeating it afterwards makes the provider reject the login for good.
- The settings window now warns when the IDE is set to forget passwords after restart. That setting makes every login, session cookie, and API key of every provider disappear when the IDE closes, which otherwise just looks like the providers logging you out.
- Login problems are now traceable in the IDE log (Help | Show Log): every login refresh records why it ran, whether it succeeded, why it was rejected, and whether another IDE changed the stored login. No tokens or keys are written to the log.

## [1.7.1] - 2026-07-29
- MCP sync targets table in settings now shows its add and remove buttons at the top.

## [1.7.0] - 2026-07-29
- Claude no longer asks you to log in again after a network or server hiccup: refreshing your login is retried, and a refresh that still fails keeps both your login and the last usage numbers instead of showing “login required”.
- Ollama Cloud quota now uses the official usage API with your API key (`GET https://ollama.com/api/usage`). Session cookies and HTML scraping were removed; one API key covers quota, web search, and the local proxy, and the stored Ollama cookies are deleted from Password Safe.
- A temporary problem no longer blanks the quota: while you are offline, timed out, rate limited, or the provider has a server hiccup, the last known usage stays on screen with its “Updated” time instead of being replaced by an error. Problems you need to act on (expired login, wrong API key) are still shown right away, and the settings page keeps showing the exact failure.
- Ollama usage parsing is now lenient: unknown fields and a reshaped or unreadable block (for example per-model details or one of the two limits) only hide that part instead of the whole quota.
- The settings page now uses the whole window: every tab grows with the dialog instead of being fixed to the height of the largest one, and the “Last quota response” and “Advertised models” boxes expand into that space rather than scrolling inside a small box with empty space below.

## [1.6.14] - 2026-07-28
- SuperGrok now shows 0% used (with reset timing) when a new/unused billing period has no usage numbers yet, instead of an empty quota section.
- MCP `subscription_tools_status` now treats OpenCode and Ollama Cloud quota as configured when their session cookie is set (not only when an API key is present).

## [1.6.13] - 2026-07-27
- The local proxy no longer reports an IDE error when a client cancels a request mid-answer (for example when you stop a running completion); an aborted connection is now treated as normal and logged quietly.

## [1.6.12] - 2026-07-27
- OpenAI tooltip now shows the individual spend cap as a single short line in credits (for example “Individual limit: 10 credits (reached)”) instead of repeating the same information twice and labelling credits as dollars.

## [1.6.11] - 2026-07-26
- OpenAI/Codex inference no longer fails when Codex version lookup is slow or unavailable; inference requests now identify the plugin directly instead of reporting a Codex CLI version.
- Reworked the README and Marketplace description around a supported-provider table and shorter feature sections.

## [1.6.10] - 2026-07-25
- Claude usage no longer fails with “Claude usage response changed.” when the extra-usage credits are reported as decimal numbers (for example `4403.0`); credit amounts now accept integers, decimals, and numeric strings.
- OpenAI tooltip no longer shows a bogus “Assigned credits: Depleted” line for Plus/Free accounts whose payload contains an empty spend-control block.
- Quota parsing is now resilient to partial payload changes: an unparsable credit or limit block (Claude windows/limits/extra usage, OpenAI credits/spend control/additional rate limits, Cursor plan/profile documents, Z.ai subscription info) only hides that block instead of breaking the whole quota display.

## [1.6.9] - 2026-07-24
- OpenAI/Codex proxy now prefers the plugin’s verified Codex client version over an older local Codex install; a newer local/npm version can still raise it.

## [1.6.8] - 2026-07-23
- Codex/team accounts no longer fail with “Request failed (200)” when OpenAI returns the newer spend-limit object shape; weekly usage and individual spend caps are shown again.

## [1.6.7] - 2026-07-21
- SuperGrok keeps the last real usage reading when Grok’s billing API returns period/plan config without usage numbers (instead of blanking the quota bar).

## [1.6.6] - 2026-07-19
- Claude popup and tooltip now show model-specific limits (for example a separate weekly cap for one model) as their own percentage bars when Claude reports them.
- The “Last used” status bar source no longer gets stuck on an idle provider: activity is now detected when any usage window grows, so work on a provider whose smaller limit (for example Claude’s 5-hour window) moves while a larger window stays put correctly switches the indicator.

## [1.6.5] - 2026-07-16
- OpenAI/Codex proxy now reports a current Codex CLI version to the upstream when the local Codex binary or npm lookup is unavailable, so GPT-5.6 models no longer fail with “requires a newer version of Codex”.
- SuperGrok billing parsing is now lenient: unknown fields and missing usage numbers are ignored instead of showing “Grok billing response changed.”, and the last good reading is kept when no usage is reported.

## [1.6.4] - 2026-07-15
- OpenAI/Codex proxy model list aligned with Codex UI GPT-5.6 family (`gpt-5.6-sol`, `gpt-5.6-terra`, `gpt-5.6-luna`) including `max`/`ultra` reasoning tiers where supported; default model is Sol.
- SuperGrok status bar no longer shows 100% / “limit reached” when weekly usage is only reported as a percent (used/limit both 0). Incomplete Grok billing payloads keep the last good reading instead of flashing an error.

## [1.6.3] - 2026-07-14
- Updated plugin description and README to cover Claude quota tracking, SuperGrok/xAI image and video generation, and the multi-provider subscription proxy.
- Local proxy request logging now redacts well-known secret fields (API keys, tokens, cookies, passwords) inside logged JSON bodies, matching the existing header redaction.

## [1.6.2] - 2026-07-11
- Claude quota refresh now silently keeps the last good reading when the Anthropic usage API returns HTTP 429 instead of showing a rate-limit error.

## [1.6.1] - 2026-07-10
- SuperGrok quota now uses the unified weekly billing endpoint (`billing?format=credits`) for weekly usage percent and reset, replacing the legacy monthly credits meter for unified-billing accounts.

## [1.6.0] - 2026-07-10
- Added Claude (Anthropic) subscription usage tracking with self-contained OAuth login (browser + paste callback) and the Claude OAuth usage API.
- Consolidated subscription image generation into one MCP tool (`subscription_image_generation`) for OpenAI/Codex and SuperGrok, with optional `targetFile` so agents can avoid large base64 payloads.
- SuperGrok image generation returns a single image URL by default, and uses b64 only when writing `targetFile`.
- Added SuperGrok/xAI Imagine video generation (`supergrok_video_generation`) using the existing SuperGrok login.
- `subscription_tools_status` now reports `image_generation_available` and `video_generation_available` per provider.
- Quota status now keeps the last good reading during short network hiccups instead of going blank.
- OpenAI and SuperGrok usage tracking recover more reliably after an expired login session.
- Quota refresh is more consistent when the status bar and chat tools refresh at the same time.
- Quota numbers stay up to date after restarting the IDE, even when usage grows slowly.
- OpenCode workspace selection is remembered automatically after the first successful lookup.
- Codex web search error messages from chat tools are easier for agents to parse.
- Local subscription proxy model lists and GitHub Copilot models stay more stable between requests and restarts.
- Local proxy requests time out more safely if an upstream provider hangs.
- Safer handling of remote images in GitHub Copilot Claude chat requests.

## [1.5.0] - 2026-07-02
- Consolidated provider-specific MCP quota tools into one `subscription_quota` tool with a provider parameter to reduce MCP tool context size.
- Consolidated per-provider list-search MCP tools (Kimi, Z.ai, MiniMax, Ollama) into one `subscription_web_search` tool with a `ListSearchProvider` enum parameter.
- Renamed the MCP toolset from `OpenAiUsageQuotaMcpToolset` to `SubscriptionUsageMcpToolset` to reflect its multi-provider scope.
- Replaced `web_search_tools_status` with `subscription_tools_status`, which reports per-provider quota configuration and web search availability.
- Web search error responses now list which search providers are currently configured so callers can retry with an available provider without an extra status call.

## [1.4.10] - 2026-06-27
- Moved IntelliJ MCP server URL sync target configuration into the MCP settings tab and added explanatory text about keeping agent configuration files aligned when the IDE MCP server port changes.
- Added proxy setup guidance for configuring the local LLM proxy in JetBrains AI Assistant or Junie CLI as a LiteLLM proxy.

## [1.4.9] - 2026-06-27
- Fixed GitHub Copilot MAI chat-completions routing by bridging `gh-mai-code-1-flash-picker` requests to the upstream `/responses` endpoint.
- Stripped unsupported `temperature` parameters from GitHub Copilot MAI bridged requests so JetBrains Junie helper calls no longer trigger upstream 400 errors.

## [1.4.8] - 2026-06-27
- Show ended or inactive GitHub Copilot subscriptions explicitly instead of displaying them as missing usage data.
- Added OpenAI-style streaming usage chunks for GitHub Copilot Claude chat-completions translation when clients request `stream_options.include_usage`.

## [1.4.7] - 2026-06-23
- Added a new Anthropic-to-OpenAI translation bridge for GitHub Copilot Claude models, exposing Claude Sonnet and Haiku through `/v1/chat/completions` and `/v1/models` for OpenAI-compatible clients such as Junie.
- Added standalone GitHub Copilot proxy login support with device-code login, clipboard copying, and local `.env` setup for API key and port configuration.
- Included Claude bridge support for streaming chunks, tool calls, legacy `functions/function_call`, JSON response mode hints, and OpenAI image URL content blocks.

## [1.4.6] - 2026-06-23
- Fixed proxy CORS preflight handling by avoiding Ktor `HttpMethod.Options` access, which could trigger illegal access exceptions at runtime.

## [1.4.5] - 2026-06-22
- Improved subscription proxy client compatibility by stripping unsupported Kimi chat temperatures, accepting string input on OpenAI/Codex `/v1/responses`, preserving GitHub Copilot GPT response fallbacks without output caps, and emulating chat stop sequences for SuperGrok.
- Cached the GitHub Copilot proxy model catalog across proxy restarts while keeping missing-model retry state in-process, so transient discovery drops are retried in the background before models are evicted.
- Added a shared Responses-backed chat-completions bridge and enabled it for GitHub Copilot GPT models that only expose `/responses` upstream.
- Adjusted Ollama proxy model metadata so models observed without reliable tool-call support are not advertised as function-calling capable to Junie and other LiteLLM-style clients.
- Fixed tool-choice compatibility for Responses-backed chat completions and downgraded unsupported forced Kimi tool choices to `auto` to avoid upstream 400s.
- Switched new GitHub Copilot logins to the Copilot CLI OAuth; log out and log back in to replace existing GitHub tokens.

## [1.4.4] - 2026-06-22
- GitHub Copilot proxy discovery now sends Copilot-compatible integration headers, advertises picker-visible non-Anthropic models on `/v1/models`, and keeps Claude models available through `/v1/model/info` and `/v1/messages`.

## [1.4.3] - 2026-06-22
- Kimi Code proxy models now use the managed `/models` endpoint plus the distinct `models.dev` Kimi For Coding catalog to expose current subscription model IDs, with `ki-kimi-for-coding` retained as a fallback.
- Hardened Kimi Code model discovery by caching fallback metadata when upstream discovery fails, validating the Kimi `models.dev` catalog endpoint, and routing prefixed fallback chat models.
- Added provider prefixes for all local proxy providers (`oa-`, `gh-`, `ki-`, `mm-`, `ol-`, `oc-`, `sg-`, `za-`) and route prefixed fallback models when discovery is stale or unavailable.

## [1.4.2] - 2026-06-21
- Fixed GitHub Copilot proxy model discovery so the proxy uses Copilot's live model metadata more accurately, including current GPT, Gemini, MAI, and Anthropic model routing.
- Fixed GitHub Copilot streaming chat compatibility for strict OpenAI clients by normalizing Copilot stream chunks into OpenAI-shaped responses.
- Hid Anthropic-only GitHub Copilot models from `/v1/models` while keeping them available through `/v1/model/info` and `/v1/messages` for Anthropic-compatible clients.
- Allowed prefixed fallback model IDs for GitHub Copilot, OpenCode Zen, and Ollama Cloud when provider model discovery is stale.

## [1.4.1] - 2026-06-21
- Ollama and OpenCode Zen proxy models now use clear provider prefixes (`ol-` and `oc-`) to avoid name collisions with similarly named models from other providers.
- Kimi proxy models are now labeled as Kimi Code, making it clearer which Kimi subscription endpoint they use.

## [1.4.0] - 2026-06-21
- The local OpenAI-compatible proxy can now use more of your subscriptions: Kimi, MiniMax, Ollama Cloud, OpenCode Zen, Z.ai, SuperGrok/xAI, and GitHub Copilot can be exposed alongside OpenAI/Codex.
- Added SuperGrok/xAI web search for MCP clients using your existing SuperGrok login.
- Improved local proxy compatibility for AI clients, including richer model discovery and better support for GitHub Copilot chat models.
- MCP web search responses now preserve provider-specific result details instead of flattening them into a simplified format.
- Settings pages now blend more consistently with the current IntelliJ theme.

## [1.3.0] - 2026-06-19
- Dropped IntelliJ IDEA 2025.x support, raising the minimum supported version to 2026.1 so the plugin can use newer Kotlin and bundled Ktor APIs.
- Show Codex Spark and other model-specific Codex quotas separately from the main Codex usage windows when OpenAI reports additional rate limits.
- Improved the local OpenAI-compatible proxy while preserving the existing client-facing API, including LiteLLM-compatible routes, scalar JSON responses, streaming responses, CORS preflight handling, usage reporting, and double-response safety.
- Restricted the integrated proxy's default CORS behavior to loopback browser origins.
- Added GitHub Enterprise host support for GitHub Copilot login and usage requests.
- Hid unlimited GitHub Copilot chat and completion windows from the popup and tooltip so only actionable limits are shown.
- Updated Cursor usage parsing for the modern usage-summary API, legacy request quotas, and on-demand/team budget fields.
- Fixed Kimi token refresh so stale access tokens can recover after an upstream 401/403 when a refresh token is available.
- Fixed Z.ai quota reset windows by mapping days, hours, minutes, and weeks to the correct units.
- Redacted secret-like fields from cached raw provider responses while preserving quota counters for debugging.

## [1.2.0] - 2026-06-18
- Added Codex reset credit display and one-click reset redemption in the quota popup, with confirmation before consuming a reset.

## [1.1.1] - 2026-06-17
- Fixed SuperGrok billing timeout responses by retrying transient Grok cancellations and showing a clearer timeout error.
- Fixed OAuth credential isolation so logging out of SuperGrok cannot clear OpenAI credentials.
- Improved OAuth token expiry handling by deriving expiry from `expires_in`, JWT `exp`, or a safe one-hour fallback.

## [1.1.0] - 2026-06-17
- Added support for **SuperGrok** monthly credit usage quotas via plugin-managed xAI/Grok OAuth and the Grok CLI billing API, including indicator, popup, settings, cache, and MCP usage access.
- Fixed provider settings so opening the settings page selects the first provider in the custom popup order instead of the alphabetically first provider.
- Split OpenAI/Codex settings into separate **Usage Tracking** and **Proxy** tabs.

## [1.0.0] - 2026-06-16
- Added a local **OpenAI-compatible proxy** backed by the existing OpenAI/Codex login for clients such as JetBrains Junie, with copyable base URL/API key setup and optional request/response logging.
- Added MCP web search tools for **OpenAI/Codex**, **Kimi**, **Z.ai**, **MiniMax**, and **Ollama**, including configurable OpenAI/Codex search controls/source metadata and a status tool that reports which search providers are configured before callers try them.
- Added hosted Codex MCP image generation, including saving generated images directly to a file.
- Added support for **GitHub Copilot** subscription usage quotas, including GitHub device login, popup/indicator display, settings, caching, and MCP usage access.
- Improved quota display consistency by showing provider usage as percentages more consistently and labeling quota windows by duration where available.

## [0.17.3] - 2026-06-07
- Preserve original raw provider responses in settings after IDE restarts
- Refresh quota providers concurrently while still waiting for all providers to finish
- Added explicit Jsoup dependency and shared form encoding logic
- Reduced duplicated provider state and quota refresh plumbing

## [0.17.2] - 2026-06-07
- Fixed OpenCode Zen credit balances not displaying when no OpenCode Go usage windows are available
- Fixed OpenCode Zen-only responses that return `null` Go quota data so billing credits still display correctly
- Show both the OpenCode Go and billing fallback responses in the OpenCode settings response viewer
- Aligned Z.ai and OpenCode icon colors with the light and dark theme palette

## [0.17.1] - 2026-06-07
- Fixed MCP sync target removal so deleting a row clears the active table editor and selection
- Fixed property picker preselection to respect a valid saved path before falling back to auto-discovery
- Updated MCP server URL sync settings and documentation for JSON, TOML, and YAML targets

## [0.17.0] - 2026-06-06
- Keep local AI clients connected to IntelliJ automatically by syncing the current MCP server URL into JSON, TOML, or YAML config files
- Set up sync targets with file validation, property selection, and live MCP server status in settings

## [0.16.0] - 2026-06-03
- Removed Gemini quota support and updated the plugin description to list the currently supported providers. Google has reoriented Gemini CLI toward Antigravity and now blocks third-party harnesses, making this integration unreliable.

## [0.15.0] - 2026-06-01
- Improved OpenAI/Codex usage decoding for business and pay-per-use plans: the indicator and popup now show assigned-credit state, individual spend cap, and workspace-level limit reasons (`workspace_member_credits_depleted`, `workspace_member_usage_limit_reached`, `workspace_owner_*`)
- Added coverage for additional real-world `self_serve_business_usage_based` and `prolite` response shapes (additional rate limits, omitted optional fields) and inferred business scenarios (balance, unlimited, individual spend cap, overage)

## [0.14.0] - 2026-06-01
- Added a dual-track percentage bar indicator that shows quota usage alongside billing period progress
- Improved 70–90% warning visibility in light mode with an orange usage color

## [0.13.0] - 2026-05-29
- Added support for **Cursor** subscription usage quotas, including popup, indicator, settings, caching, and MCP tooling
- Cursor auth now supports browser session cookies (`WorkosCursorSessionToken` from cursor.com), with optional fallback to local Cursor IDE state

## [0.12.0] - 2026-05-27
- Added support for **Gemini** subscription usage quotas
- Improved settings layout: provider icons now act as clickable tabs and support drag-to-reorder

## [0.11.0] - 2026-05-06
- Unified "limit reached" warnings across all providers with a clear red status message in the popup
- Hovering over the indicator now shows a detailed, compact summary of usage for all active limits
- Improved reliability: percentage and reset time stay visible in the toolbar even when out of quota
- Fixed a bug where the preferred quota source would occasionally reset to OpenAI
- Cleaner, more consistent time and duration formatting across the entire UI


## [0.10.2] - 2026-05-06
- Stabilized OpenAI quota response parsing (added hysteresis) to prevent the "Last used" source indicator from bouncing incorrectly when usage drops slightly from 100% to 99%

## [0.10.1] - 2026-04-30
- Fixed MCP tools for OpenCode and Ollama to always return properly serialized JSON instead of raw response data

## [0.10.0] - 2026-04-29
- Added support for **Z.ai**, **MiniMax**, and **Kimi** usage quotas
- Quota popup provider order is now customizable via drag-and-drop in settings
- Improved popup sizing stability: no more flickering, shrinks correctly when sections hide
- Normalized Ollama icon colors for light/dark themes

## [0.9.1] - 2026-04-28
- Fixed "Last used" indicator source to detect the active provider by actual usage increase, not just fetch timestamp
- Fixed status bar not repainting on Ollama quota updates
- Removed balance from the OpenCode indicator bar to save space

## [0.9.0] - 2026-04-28
- Added support for Ollama Cloud usage quotas, including popup, indicator, settings, caching, and MCP tooling
- Improved quota popup stability while provider data loads asynchronously
- Made indicator display rules more consistent across OpenAI, OpenCode Go, and Ollama Cloud
- Grouped provider refresh timestamps in the popup footer

## [0.8.0] - 2026-04-26
- Added support for OpenCode Go subscription usage quotas
- Added MCP tooling support for OpenCode usage queries
- Renamed plugin to "LLM Subscription Usage"
- Various UI and UX improvements
- Fixed classpath issue with `kotlinx.serialization.json` dependency

## [0.7.3] - 2026-04-18
- Improved login stability to avoid incorrect signed-out states and unnecessary credential resets
- Made quota parsing and persistence more robust when OpenAI returns incomplete or unexpected responses

## [0.7.2] - 2026-04-14
- Fixed indicator always showing the correct 100% when the Codex limit is reached, using the reset time of the window that keeps usage blocked the longest

## [0.7.1] - 2026-04-08
- Switched OAuth networking and callback server handling from Ktor to Java standard classes (`java.net.http.HttpClient` and `HttpServer`) to avoid runtime conflicts on IntelliJ 2025.3
- Improved OAuth login error handling and callback reachability diagnostics
- Added a "Copy URL" fallback action during login in plugin settings

## [0.7.0] - 2026-04-04
- Added an indicator location setting so the quota icon can live in the main toolbar or the status bar

## [0.6.1] - 2026-04-04
- Fixed login/logout edge cases that could leave authentication in a bad state
- Fixed the quota popup so it updates while it is open
- Fixed the quota popup not closing when opening settings
- Moved the plugin settings page under `Tools`

## [0.6.0] - 2026-04-03
- Migrated the plugin codebase to Kotlin
- Reworked the status bar, popup, and settings UI

## [0.5.0] - 2026-04-03
- Access to usage quota with MCP tooling

## [0.4.1] - 2026-03-28
- Expanded cake diagram icons to full 5% steps from 0% to 100%

## [0.4.0] - 2026-03-23
- Added different display modes for the status bar
- Added a settings button to the quota popup

## [0.3.1] - 2026-03-16
- Explicit icons for dark and light mode
- Improved plugin description and documentation

## [0.3.0] - 2026-03-14
- Improved layout of quota state popup
- Added "review" quota to quota state popup

## [0.2.2] - 2026-03-05
- First public release
- Status bar widget showing quick quota state

[Unreleased]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/2.0.1...HEAD
[2.0.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/2.0.0...2.0.1
[2.0.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.35.0...2.0.0
[1.35.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.34.0...1.35.0
[1.34.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.33.0...1.34.0
[1.33.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.32.0...1.33.0
[1.32.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.31.1...1.32.0
[1.31.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.31.0...1.31.1
[1.31.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.30.0...1.31.0
[1.30.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.29.0...1.30.0
[1.29.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.28.3...1.29.0
[1.28.3]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.28.2...1.28.3
[1.28.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.28.1...1.28.2
[1.28.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.28.0...1.28.1
[1.28.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.27.3...1.28.0
[1.27.3]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.27.2...1.27.3
[1.27.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.27.1...1.27.2
[1.27.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.27.0...1.27.1
[1.27.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.26.0...1.27.0
[1.26.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.25.0...1.26.0
[1.25.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.24.2...1.25.0
[1.24.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.24.1...1.24.2
[1.24.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.24.0...1.24.1
[1.24.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.23.0...1.24.0
[1.23.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.22.0...1.23.0
[1.22.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.21.1...1.22.0
[1.21.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.21.0...1.21.1
[1.21.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.20.1...1.21.0
[1.20.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.20.0...1.20.1
[1.20.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.19.1...1.20.0
[1.19.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.19.0...1.19.1
[1.19.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.18.1...1.19.0
[1.18.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.18.0...1.18.1
[1.18.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.17.4...1.18.0
[1.17.4]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.17.3...1.17.4
[1.17.3]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.17.2...1.17.3
[1.17.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.17.1...1.17.2
[1.17.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.17.0...1.17.1
[1.17.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.16.0...1.17.0
[1.16.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.15.11...1.16.0
[1.15.11]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.15.10...1.15.11
[1.15.10]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.15.9...1.15.10
[1.15.9]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.15.8...1.15.9
[1.15.8]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.15.7...1.15.8
[1.15.7]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.15.6...1.15.7
[1.15.6]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.15.5...1.15.6
[1.15.5]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.15.4...1.15.5
[1.15.4]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.15.3...1.15.4
[1.15.3]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.15.2...1.15.3
[1.15.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.15.1...1.15.2
[1.15.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.15.0...1.15.1
[1.15.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.14.0...1.15.0
[1.14.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.13.6...1.14.0
[1.13.6]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.13.5...1.13.6
[1.13.5]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.13.4...1.13.5
[1.13.4]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.13.3...1.13.4
[1.13.3]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.13.2...1.13.3
[1.13.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.13.1...1.13.2
[1.13.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.13.0...1.13.1
[1.13.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.12.2...1.13.0
[1.12.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.12.1...1.12.2
[1.12.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.12.0...1.12.1
[1.12.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.11.7...1.12.0
[1.11.7]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.11.6...1.11.7
[1.11.6]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.11.5...1.11.6
[1.11.5]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.11.4...1.11.5
[1.11.4]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.11.3...1.11.4
[1.11.3]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.11.2...1.11.3
[1.11.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.11.1...1.11.2
[1.11.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.11.0...1.11.1
[1.11.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.10.5...1.11.0
[1.10.5]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.10.4...1.10.5
[1.10.4]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.10.3...1.10.4
[1.10.3]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.10.2...1.10.3
[1.10.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.10.1...1.10.2
[1.10.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.10.0...1.10.1
[1.10.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.9.1...1.10.0
[1.9.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.9.0...1.9.1
[1.9.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.8.1...1.9.0
[1.8.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.8.0...1.8.1
[1.8.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.7.9...1.8.0
[1.7.9]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.7.8...1.7.9
[1.7.8]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.7.7...1.7.8
[1.7.7]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.7.6...1.7.7
[1.7.6]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.7.5...1.7.6
[1.7.5]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.7.4...1.7.5
[1.7.4]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.7.3...1.7.4
[1.7.3]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.7.2...1.7.3
[1.7.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.7.1...1.7.2
[1.7.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.7.0...1.7.1
[1.7.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.14...1.7.0
[1.6.14]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.13...1.6.14
[1.6.13]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.12...1.6.13
[1.6.12]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.11...1.6.12
[1.6.11]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.10...1.6.11
[1.6.10]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.9...1.6.10
[1.6.9]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.8...1.6.9
[1.6.8]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.7...1.6.8
[1.6.7]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.6...1.6.7
[1.6.6]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.5...1.6.6
[1.6.5]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.4...1.6.5
[1.6.4]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.3...1.6.4
[1.6.3]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.2...1.6.3
[1.6.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.1...1.6.2
[1.6.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.6.0...1.6.1
[1.6.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.5.0...1.6.0
[1.5.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.4.10...1.5.0
[1.4.10]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.4.9...1.4.10
[1.4.9]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.4.8...1.4.9
[1.4.8]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.4.7...1.4.8
[1.4.7]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.4.6...1.4.7
[1.4.6]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.4.5...1.4.6
[1.4.5]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.4.4...1.4.5
[1.4.4]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.4.3...1.4.4
[1.4.3]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.4.2...1.4.3
[1.4.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.4.1...1.4.2
[1.4.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.4.0...1.4.1
[1.4.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.3.0...1.4.0
[1.3.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.2.0...1.3.0
[1.2.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.1.1...1.2.0
[1.1.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.1.0...1.1.1
[1.1.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/1.0.0...1.1.0
[1.0.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.17.3...1.0.0
[0.17.3]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.17.2...0.17.3
[0.17.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.17.1...0.17.2
[0.17.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.17.0...0.17.1
[0.17.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.16.0...0.17.0
[0.16.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.15.0...0.16.0
[0.15.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.14.0...0.15.0
[0.14.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.13.0...0.14.0
[0.13.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.12.0...0.13.0
[0.12.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.11.0...0.12.0
[0.11.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.10.2...0.11.0
[0.10.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.10.1...0.10.2
[0.10.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.10.0...0.10.1
[0.10.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.9.1...0.10.0
[0.9.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.9.0...0.9.1
[0.9.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.8.0...0.9.0
[0.8.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.7.3...0.8.0
[0.7.3]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.7.2...0.7.3
[0.7.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.7.1...0.7.2
[0.7.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.7.0...0.7.1
[0.7.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.6.1...0.7.0
[0.6.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.6.0...0.6.1
[0.6.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.5.0...0.6.0
[0.5.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.4.1...0.5.0
[0.4.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.4.0...0.4.1
[0.4.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.3.1...0.4.0
[0.3.1]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.3.0...0.3.1
[0.3.0]: https://github.com/moritzfl/llm-subscription-usage-intellij/compare/0.2.2...0.3.0
[0.2.2]: https://github.com/moritzfl/llm-subscription-usage-intellij/commits/0.2.2
