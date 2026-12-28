/*
 * Copyright (C) 2026 nilscrafthd and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package io.github.nilscrafthd.spicylyrics

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString

/** What the settings page sends back with `window.sendMessage` (a JSON string). */
@Serializable
internal data class ConfigSubmission(
    val apiUrl: String = "",
    val apiKey: String = "",
    val removeKey: Boolean = false,
    val reset: Boolean = false,
    /** Absent in messages of older pages: keep the saved choice. */
    val canvas: Boolean? = null,
)

/**
 * The new settings for a page [message], or null when it cannot be read. Invalid fields keep
 * their [current] value (the page checks them too); a blank key field keeps the saved key.
 */
internal fun applySubmission(current: SpicyLyricsConfig, message: String): SpicyLyricsConfig? {
    val submission = runCatching { spicyJson.decodeFromString<ConfigSubmission>(message) }.getOrNull()
        ?: return null
    if (submission.reset) return SpicyLyricsConfig()
    val url = submission.apiUrl.takeIf { it.isNotBlank() }?.let(::normalizeApiUrl)
        ?: if (submission.apiUrl.isBlank()) DEFAULT_PROXY_URL else current.apiUrl
    val key = when {
        submission.removeKey -> null
        submission.apiKey.isBlank() -> current.apiKey
        else -> normalizeApiKey(submission.apiKey) ?: current.apiKey
    }
    return SpicyLyricsConfig(apiUrl = url, apiKey = key, canvas = submission.canvas ?: current.canvas)
}

internal fun escapeHtml(value: String): String = buildString {
    for (c in value) when (c) {
        '&' -> append("&amp;")
        '<' -> append("&lt;")
        '>' -> append("&gt;")
        '"' -> append("&quot;")
        '\'' -> append("&#39;")
        else -> append(c)
    }
}

/**
 * The settings page shown by [RealCoreAPI.configure]. The saved key is never written into the
 * page: it only says that one is saved.
 */
internal fun configPageHtml(config: SpicyLyricsConfig): String {
    val url = escapeHtml(config.apiUrl)
    val proxy = escapeHtml(DEFAULT_PROXY_URL)
    val official = escapeHtml(OFFICIAL_API_URL)
    val canvasChecked = if (config.canvas) " checked" else ""
    val keyState = if (config.apiKey != null) {
        """<p class="ok">A key is saved. Leave the field empty to keep it.</p>
           <label class="row"><input id="removeKey" type="checkbox"> Remove the saved key</label>"""
    } else {
        """<p class="hint">No key saved: requests go through the community proxy.</p>
           <input id="removeKey" type="hidden" value="">"""
    }
    return """<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Spicy Lyrics</title>
<style>
  /* The host WebView loads this as data/HTML content without app colors, and Android's WebView
     does not apply prefers-color-scheme to it: without explicit colors the text renders black on
     the dark background. Fixed dark palette, like the Last.fm plugin's login page. */
  :root { color-scheme: dark; }
  body { background: #141414; color: #f0f0f0; font-family: system-ui, sans-serif; padding: 20px; max-width: 520px; margin: 0 auto; line-height: 1.45; }
  h2 { margin-top: 0; }
  label { display: block; font-weight: 600; margin: 16px 0 6px; }
  label.row { font-weight: normal; display: flex; gap: 8px; align-items: center; }
  input[type=url], input[type=password] { width: 100%; padding: 9px 10px; box-sizing: border-box; font-size: 15px; background: #1e1e1e; color: #f0f0f0; border: 1px solid #3d3d3d; border-radius: 8px; }
  input:focus { outline: none; border-color: #e0b34d; }
  .hint { color: #b8b8b8; font-size: 14px; margin: 6px 0; }
  .ok { color: #7bc47f; font-size: 14px; margin: 6px 0; }
  .err { color: #ff8a80; font-size: 14px; min-height: 1.2em; }
  .buttons { display: flex; gap: 10px; margin-top: 20px; flex-wrap: wrap; }
  button { padding: 9px 16px; font-size: 15px; cursor: pointer; background: #262626; color: #f0f0f0; border: 1px solid #3d3d3d; border-radius: 8px; }
  button:hover { background: #303030; }
  footer { margin-top: 28px; font-size: 13px; color: #8f8f8f; }
</style>
</head>
<body>
<h2>Spicy Lyrics</h2>
<p class="hint">Word-synced lyrics from the Spicy Lyrics developer API. Without settings the plugin uses
the community proxy, which needs no key.</p>
<form id="form" autocomplete="off">
  <label for="apiUrl">API address</label>
  <input id="apiUrl" type="url" value="$url" placeholder="$proxy" spellcheck="false">
  <p class="hint">Default: $proxy. With your own key the official API ($official) is used unless you enter another address. Running a proxy yourself? Enter its address, e.g. https://proxy.example or http://192.168.1.20:8080.</p>

  <label for="apiKey">Own API key (optional)</label>
  <input id="apiKey" type="password" placeholder="Bearer key from developers.spicylyrics.org" spellcheck="false">
  $keyState

  <p class="hint">Only Apple Music lyrics? Spicy Lyrics gives community syncs to approved apps only. Ask hi@spicylyrics.org to approve the app of your key. Songs without a community sync always use Apple Music.</p>

  <label class="row"><input id="canvas" type="checkbox"$canvasChecked> Look up canvas videos</label>
  <p class="hint">A short looping video for many tracks. Spotube shows it behind the lyrics or as the cover once you pick that in the lyrics options (off by default). Needs the community proxy or a proxy of your own; the official API has none.</p>

  <p id="error" class="err"></p>
  <div class="buttons">
    <button type="submit">Save</button>
    <button type="button" id="reset">Reset to defaults</button>
  </div>
</form>
<footer>Lyrics by Spicy Lyrics (spicylyrics.org) and their community. This plugin is not affiliated with Spicy Lyrics.</footer>
<script>
(function () {
  function send(data) {
    if (typeof window.sendMessage === "function") window.sendMessage(JSON.stringify(data));
  }
  function validUrl(v) {
    if (v === "") return true;
    try {
      var u = new URL(v);
      var local = /^(localhost|[^.]+\.localhost|127(\.\d{1,3}){3}|10(\.\d{1,3}){3}|192\.168(\.\d{1,3}){2}|172\.(1[6-9]|2\d|3[01])(\.\d{1,3}){2})$/i.test(u.hostname);
      var scheme = u.protocol === "https:" || (u.protocol === "http:" && local);
      return scheme && u.hostname !== "" && u.username === "" && u.password === "" && u.search === "" && u.hash === "";
    } catch (e) { return false; }
  }
  var form = document.getElementById("form");
  var error = document.getElementById("error");
  form.addEventListener("submit", function (e) {
    e.preventDefault();
    var url = document.getElementById("apiUrl").value.trim();
    var key = document.getElementById("apiKey").value.trim();
    var remove = document.getElementById("removeKey");
    if (!validUrl(url)) { error.textContent = "The address must be an https URL (http only for this computer or your local network) without credentials or query."; return; }
    if (key !== "" && !/^[\x21-\x7e]{1,256}${'$'}/.test(key)) { error.textContent = "The key contains characters an API key cannot have."; return; }
    send({ apiUrl: url, apiKey: key, removeKey: remove.type === "checkbox" && remove.checked, canvas: document.getElementById("canvas").checked });
  });
  document.getElementById("reset").addEventListener("click", function () { send({ reset: true }); });
})();
</script>
</body>
</html>
"""
}
