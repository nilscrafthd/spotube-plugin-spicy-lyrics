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

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import net.swiftzer.semver.SemVer
import org.spotube.plugin_interfaces.host_apis.WebViewAPI
import org.spotube.plugin_interfaces.plugin_apis.core.CoreAPI
import org.spotube.plugin_interfaces.plugin_apis.core.PluginUpdateInfo

/** No login: the plugin works without one. Settings live behind [configure]. */
class RealCoreAPI(
    private val webViewAPI: WebViewAPI,
    private val configStore: SpicyLyricsConfigStore,
) : CoreAPI {
    override suspend fun checkPluginUpdates(currentVersion: SemVer): PluginUpdateInfo? = null

    override fun supportMarkdownText(currentVersion: SemVer): String =
        "Lyrics are provided by [Spicy Lyrics](https://spicylyrics.org) and its community. " +
            "Report plugin problems at https://github.com/nilscrafthd/spotube-plugin-spicy-lyrics/issues."

    override val requiresAuthentication = false

    private val loggedInState = MutableStateFlow(false)
    override val loggedInFlow: StateFlow<Boolean> = loggedInState.asStateFlow()

    override suspend fun login() {}

    override suspend fun logout() {}

    override suspend fun configure() {
        val current = configStore.load()
        webViewAPI.navigateToHTML(configPageHtml(current))
        val message = merge(
            webViewAPI.postMessagesFlow().map<String, String?> { it },
            webViewAPI.webviewClosedFlow().map<Unit, String?> { null }
        ).first() ?: return
        applySubmission(current, message)?.let { configStore.save(it) }
        webViewAPI.exitWebView()
    }
}
