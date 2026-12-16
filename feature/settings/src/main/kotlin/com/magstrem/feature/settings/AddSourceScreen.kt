package com.magstrem.feature.settings

import com.magstrem.core.designsystem.tvRowGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.TvTextField

@Composable
fun AddSourceScreen(onDone: () -> Unit, viewModel: AddSourceViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.done) { if (s.done) onDone() }
    AmbientBackground {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp).width(720.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                when (s.kind) {
                    SourceKind.M3U -> "Add M3U playlist"
                    SourceKind.XTREAM -> "Add Xtream Codes account"
                    SourceKind.EPG -> "Add XMLTV guide"
                },
                style = MaterialTheme.typography.displaySmall,
            )
            Text(
                when (s.kind) {
                    SourceKind.M3U -> "M3U, M3U8, XSPF, PLS and plain-text lists are detected automatically. Credentials in the URL are stored encrypted on this TV."
                    SourceKind.XTREAM -> "Your login is checked with the server before it is saved, and the password is stored encrypted on this TV."
                    SourceKind.EPG -> "XMLTV (.xml or .xml.gz). Channels are linked automatically; uncertain matches wait for your confirmation."
                },
                style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
            )
            val width = Modifier.width(720.dp)
            TvTextField(s.name, { v -> viewModel.update { copy(name = v) } }, "Name", width, placeholder = "My provider", onScreenKeyboard = true)
            TvTextField(
                s.url, { v -> viewModel.update { copy(url = v) } },
                if (s.kind == SourceKind.XTREAM) "Server address" else "URL", width,
                placeholder = if (s.kind == SourceKind.XTREAM) "http://provider.example:8080" else "https://…",
                keyboardType = KeyboardType.Uri, onScreenKeyboard = true)
            when (s.kind) {
                SourceKind.M3U -> {
                    TvTextField(s.epgUrl, { v -> viewModel.update { copy(epgUrl = v) } }, "Guide URL (optional)", width, placeholder = "Leave empty to use the playlist's url-tvg", keyboardType = KeyboardType.Uri, onScreenKeyboard = true)
                    TvTextField(s.userAgent, { v -> viewModel.update { copy(userAgent = v) } }, "User-Agent (optional)", width, imeAction = ImeAction.Done, onImeAction = viewModel::submit, onScreenKeyboard = true)
                }
                SourceKind.XTREAM -> {
                    TvTextField(s.username, { v -> viewModel.update { copy(username = v) } }, "Username", width, onScreenKeyboard = true)
                    TvTextField(s.password, { v -> viewModel.update { copy(password = v) } }, "Password", width, isPassword = true, imeAction = ImeAction.Done, onImeAction = viewModel::submit, onScreenKeyboard = true)
                }
                SourceKind.EPG -> Unit
            }
            s.error?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = MagColors.Live) }
            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                MagButton(if (s.kind == SourceKind.XTREAM) "Sign in and add" else "Add", viewModel::submit, enabled = !s.busy)
                MagButton("Cancel", onDone, enabled = !s.busy)
                if (s.busy) LoadingSpinner(size = 28.dp)
            }
        }
    }
}
