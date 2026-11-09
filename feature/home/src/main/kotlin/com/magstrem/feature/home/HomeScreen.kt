package com.magstrem.feature.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.LiveBadge
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagChip
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.MagType
import com.magstrem.core.designsystem.PosterCard
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.StateMessage
import com.magstrem.core.designsystem.Tag
import com.magstrem.core.designsystem.WideCard
import com.magstrem.core.designsystem.isLiveNow
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.designsystem.kickoffText
import com.magstrem.core.designsystem.shortTitle
import com.magstrem.core.designsystem.statusText
import com.magstrem.core.model.Channel
import com.magstrem.core.model.HomeRow
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.Reminder
import com.magstrem.core.model.ResumeEntry
import com.magstrem.core.model.Sport
import java.text.DateFormat
import java.util.Date

@Composable
fun HomeScreen(
    onPlay: (Long) -> Unit,
    onOpenCategory: (Long, Long) -> Unit,
    onAddPlaylist: () -> Unit,
    onSwitchProfile: () -> Unit,
    onSearch: () -> Unit,
    onGuide: () -> Unit,
    onPlayReminder: (Reminder) -> Unit,
    onResume: (ResumeEntry) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onOpenFixture: (String) -> Unit = {},
    onMultiView: (Long) -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AmbientBackground {
        when {
            state.loading -> LoadingSpinner(Modifier.align(Alignment.Center))
            state.playlists.isEmpty() && state.resume.isEmpty() -> StateMessage(
                title = "Welcome to MagStrem AI",
                message = "Add your IPTV playlist (M3U URL or Xtream Codes login) to get started. MagStrem does not provide any channels.",
                actionLabel = "Add playlist",
                onAction = onAddPlaylist,
                modifier = Modifier.align(Alignment.Center),
            )
            else -> HomeContent(state, onPlay, onOpenCategory, onGuide, onPlayReminder, onResume, onOpenMedia, onOpenFixture, onMultiView)
        }
    }
}

@Composable
private fun HomeContent(
    state: HomeUiState,
    onPlay: (Long) -> Unit,
    onOpenCategory: (Long, Long) -> Unit,
    onGuide: () -> Unit,
    onPlayReminder: (Reminder) -> Unit,
    onResume: (ResumeEntry) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onOpenFixture: (String) -> Unit,
    onMultiView: (Long) -> Unit,
) {
    val heroFocus = remember { FocusRequester() }
    val hero = state.hero
    LaunchedEffect(hero != null) { if (hero != null) heroFocus.requestWhenReady() }
    val now = System.currentTimeMillis()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        item(key = "hero") {
            if (hero != null) Hero(hero, heroFocus, state.refreshing, onPlay, onGuide, onResume, onOpenFixture, onMultiView)
            else Column(Modifier.padding(start = 35.dp, top = 40.dp)) {
                Text("MAGSTREM", style = MagType.ScreenTitle, color = MagColors.Amber)
                if (state.refreshing) Tag("Updating playlists and guide…")
            }
        }
        if (state.liveSports.isNotEmpty()) shelf("live", "Live now", "Updated every minute") {
            items(state.liveSports, key = { it.fixture.id }) { s ->
                val f = s.fixture
                WideCard(
                    title = f.shortTitle(), live = true, source = s.channel?.channelName,
                    subtitle = listOfNotNull(f.league.name, f.statusText(), f.scoreLine).joinToString(" · "),
                    onClick = { s.channel?.let { onPlay(it.channelId) } ?: onOpenFixture(f.id) },
                    onLongClick = { onOpenFixture(f.id) },
                )
            }
        }
        if (state.teamGames.isNotEmpty()) shelf("teams", "Your teams", "From your favourites") {
            items(state.teamGames, key = { "t" + it.fixture.id }) { s ->
                val f = s.fixture
                WideCard(
                    title = f.shortTitle(), live = f.isLiveNow,
                    subtitle = listOfNotNull(s.channel?.channelName, if (f.isLiveNow) f.statusText() else f.kickoffText(), f.scoreLine).joinToString(" · "),
                    onClick = { if (f.isLiveNow && s.channel != null) onPlay(s.channel!!.channelId) else onOpenFixture(f.id) },
                )
            }
        }
        state.layout.filter { it.enabled }.map { it.row }.forEach { row ->
            when (row) {
                HomeRow.RESUME_MEDIA -> if (state.resume.isNotEmpty()) shelf(row.name, row.title) {
                    items(state.resume, key = { it.key.encode() }) { e ->
                        val ep = if (e.seasonNumber != null && e.episodeNumber != null) "S${e.seasonNumber} · E${e.episodeNumber}" else null
                        WideCard(
                            title = e.seriesTitle ?: e.title, imageUrl = e.backdropUrl ?: e.posterUrl, progress = e.progress.fraction,
                            subtitle = listOfNotNull(ep, "${(e.progress.fraction * 100).toInt()}% watched").joinToString(" · "),
                            onClick = { onResume(e) },
                        )
                    }
                }
                HomeRow.ON_NOW -> if (state.onNow.isNotEmpty()) shelf(row.name, row.title, "From your guide") {
                    items(state.onNow, key = { "n" + it.channel.id }) { n ->
                        val left = ((n.programme.stopMillis - now) / 60_000).coerceAtLeast(0)
                        WideCard(
                            title = n.programme.title, subtitle = "${n.channel.name} · $left min left",
                            progress = n.programme.progressAt(now), source = n.channel.number.toString(),
                            onClick = { onPlay(n.channel.id) },
                        )
                    }
                }
                HomeRow.FOR_YOU_NOW -> if (state.forYouNow.isNotEmpty()) shelf(row.name, row.title, "Learned on this TV") {
                    items(state.forYouNow, key = { "u" + it.channel.id }) { r ->
                        WideCard(title = r.channel.name, subtitle = r.reason, onClick = { onPlay(r.channel.id) }, imageUrl = null)
                    }
                }
                HomeRow.FOR_YOU_MEDIA -> if (state.forYouMedia.isNotEmpty()) shelf(row.name, row.title) {
                    items(state.forYouMedia, key = { it.item.key.encode() }) { r ->
                        PosterCard(title = r.item.title, subtitle = r.reason, imageUrl = r.item.posterUrl, onClick = { onOpenMedia(r.item) })
                    }
                }
                HomeRow.CONTINUE_WATCHING -> if (state.recent.isNotEmpty()) channelShelf(row.name, row.title, state.recent, state, now, onPlay)
                HomeRow.FAVORITES -> if (state.favorites.isNotEmpty()) channelShelf(row.name, row.title, state.favorites, state, now, onPlay)
                HomeRow.REMINDERS -> if (state.reminders.isNotEmpty()) shelf(row.name, row.title) {
                    val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    items(state.reminders, key = { "r" + it.id }) { r ->
                        WideCard(title = r.title, subtitle = "${r.channelName} · ${fmt.format(Date(r.startMillis))}", onClick = { onPlayReminder(r) })
                    }
                }
                HomeRow.CATEGORIES -> if (state.categories.isNotEmpty()) item(key = row.name) {
                    Column(Modifier.padding(start = 35.dp)) {
                        SectionTitle("Browse ${state.playlists.first().name}")
                        LazyRow(Modifier.focusRestorer(), horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(vertical = 7.dp, horizontal = 2.dp)) {
                            items(state.categories, key = { "c" + it.id }) { c ->
                                MagChip("${c.name}  ${c.channelCount}", selected = false, onClick = { onOpenCategory(c.playlistId, c.id) })
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.channelShelf(key: String, title: String, list: List<Channel>, state: HomeUiState, now: Long, onPlay: (Long) -> Unit) =
    shelf(key, title) {
        items(list, key = { key + it.id }) { ch ->
            val p = state.onNow.firstOrNull { it.channel.id == ch.id }?.programme
            WideCard(
                title = ch.name, subtitle = p?.title ?: ch.categoryName, source = ch.number.toString(),
                progress = p?.progressAt(now), imageUrl = null, onClick = { onPlay(ch.id) },
            )
        }
    }

/** A titled horizontal row; re-entering it returns to the card focused last. */
private fun LazyListScope.shelf(key: String, title: String, note: String? = null, content: LazyListScope.() -> Unit) = item(key = key) {
    Column {
        SectionTitle(title, Modifier.padding(start = 35.dp), note = note)
        LazyRow(
            Modifier.focusRestorer(),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            contentPadding = PaddingValues(start = 35.dp, end = 35.dp, top = 6.dp, bottom = 10.dp),
            content = content,
        )
    }
}

@Composable
private fun Hero(
    hero: HomeHero,
    focus: FocusRequester,
    refreshing: Boolean,
    onPlay: (Long) -> Unit,
    onGuide: () -> Unit,
    onResume: (ResumeEntry) -> Unit,
    onOpenFixture: (String) -> Unit,
    onMultiView: (Long) -> Unit,
) {
    val sport = (hero as? HomeHero.Match)?.item?.fixture?.sport
    Box(Modifier.fillMaxWidth().height(300.dp)) {
        // Art: warm glow, a line drawing of the sport's playing surface, fading into the page.
        Box(
            Modifier.fillMaxSize().drawBehind {
                drawRect(Brush.linearGradient(listOf(MagColors.Night, Color(0xFF141A33), Color(0xFF241A2A)), start = Offset(0f, 0f), end = Offset(size.width, size.height * 0.8f)))
                drawRect(Brush.radialGradient(listOf(Color(0x55FFB547), Color.Transparent), center = Offset(size.width * 0.78f, size.height * 0.3f), radius = size.width * 0.42f))
                drawRect(Brush.radialGradient(listOf(Color(0x445B8CFF), Color.Transparent), center = Offset(size.width * 0.92f, size.height * 0.85f), radius = size.width * 0.35f))
            },
        )
        Canvas(Modifier.fillMaxHeight().fillMaxWidth(0.58f).align(Alignment.TopEnd)) { surface(sport) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to MagColors.Night)))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0.05f to MagColors.Night, 0.6f to Color.Transparent)))

        Column(Modifier.align(Alignment.BottomStart).padding(start = 35.dp, bottom = 22.dp).widthIn(max = 520.dp)) {
            when (hero) {
                is HomeHero.Match -> {
                    val f = hero.item.fixture
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        if (f.isLiveNow) LiveBadge()
                        Tag(listOfNotNull(f.league.name, f.round, f.statusText()).joinToString(" · "))
                    }
                    HeroTitle(f.home.shortName ?: f.home.name, f.away.shortName ?: f.away.name)
                    val desc = hero.programme?.description ?: listOfNotNull(f.venue, hero.item.channel?.let { "On ${it.channelName}" }).joinToString(" · ").ifBlank { null }
                    if (desc != null) HeroText(desc)
                    Row(Modifier.padding(top = 10.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                        f.scoreLine?.let { Text(it, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold, fontSize = 12.sp), color = MagColors.Text) }
                        hero.item.channel?.let { Text(it.channelName, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp), color = MagColors.Mute) }
                        if (refreshing) Text("Updating guide…", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp), color = MagColors.Mute)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val ch = hero.item.channel
                        if (ch != null) MagButton("Watch live", onClick = { onPlay(ch.channelId) }, icon = MagIcons.Play, modifier = Modifier.focusRequester(focus))
                        MagButton("Match centre", onClick = { onOpenFixture(f.id) }, icon = MagIcons.Sports, modifier = if (ch == null) Modifier.focusRequester(focus) else Modifier)
                        if (ch != null) MagButton("MultiView", onClick = { onMultiView(ch.channelId) }, icon = MagIcons.MultiView)
                    }
                }
                is HomeHero.OnNow -> {
                    val p = hero.item.programme
                    val now = System.currentTimeMillis()
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Tag("On now · ${hero.item.channel.name}")
                    }
                    Text(p.title.uppercase(), style = MagType.Hero.copy(fontSize = if (p.title.length > 24) 38.sp else 52.sp, lineHeight = if (p.title.length > 24) 38.sp else 48.sp),
                        color = MagColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp, bottom = 9.dp))
                    p.description?.let { HeroText(it) }
                    Row(Modifier.padding(top = 10.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                        Text("${((p.stopMillis - now) / 60_000).coerceAtLeast(0)} min left", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp), color = MagColors.Live)
                        Text("Channel ${hero.item.channel.number}", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp), color = MagColors.Mute)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MagButton("Watch live", onClick = { onPlay(hero.item.channel.id) }, icon = MagIcons.Play, modifier = Modifier.focusRequester(focus))
                        MagButton("Live guide", onClick = onGuide, icon = MagIcons.Guide)
                    }
                }
                is HomeHero.Resume -> {
                    val e = hero.entry
                    Tag("Continue watching")
                    Text((e.seriesTitle ?: e.title).uppercase(), style = MagType.Hero, color = MagColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp, bottom = 9.dp))
                    if (e.seriesTitle != null) HeroText(e.title)
                    Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MagButton("Resume", onClick = { onResume(e) }, icon = MagIcons.Play, modifier = Modifier.focusRequester(focus))
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroTitle(home: String, away: String) {
    Text(
        buildAnnotatedString {
            append(home.uppercase()); append(" ")
            withStyle(SpanStyle(color = MagColors.Amber)) { append("V") }
            append(" "); append(away.uppercase())
        },
        style = MagType.Hero.copy(fontSize = if (home.length + away.length > 20) 42.sp else 52.sp),
        color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 10.dp, bottom = 9.dp),
    )
}

@Composable
private fun HeroText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = Color(0xFFCFCCC3), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(380.dp))
}

/** A thin amber line drawing of the playing surface (or a soft disc for non-sport content). */
private fun DrawScope.surface(sport: Sport?) {
    val c = MagColors.Amber.copy(alpha = 0.35f)
    val st = Stroke(width = 1.5.dp.toPx())
    val cx = size.width * 0.62f
    val cy = size.height * 0.48f
    drawCircle(MagColors.Amber.copy(alpha = 0.13f), radius = size.height * 0.23f, center = Offset(size.width * 0.82f, size.height * 0.15f))
    when (sport) {
        Sport.SOCCER, null -> {
            val rx = size.width * 0.32f; val ry = size.height * 0.33f
            drawOval(c, Offset(cx - rx, cy - ry), Size(rx * 2, ry * 2), style = st)
            drawOval(c, Offset(cx - rx * 0.35f, cy - ry * 0.36f), Size(rx * 0.7f, ry * 0.72f), style = st)
            drawLine(c, Offset(cx, cy - ry), Offset(cx, cy + ry), st.width)
            drawLine(c, Offset(cx - rx, cy), Offset(cx + rx, cy), st.width)
        }
        Sport.BASKETBALL -> {
            val w = size.width * 0.62f; val h = size.height * 0.62f
            val l = cx - w / 2; val t = cy - h / 2
            drawRect(c, Offset(l, t), Size(w, h), style = st)
            drawLine(c, Offset(cx, t), Offset(cx, t + h), st.width)
            drawCircle(c, radius = h * 0.17f, center = Offset(cx, cy), style = st)
            drawArc(c, -90f, 180f, false, Offset(l - h * 0.42f, cy - h * 0.42f), Size(h * 0.84f, h * 0.84f), style = st)
            drawArc(c, 90f, 180f, false, Offset(l + w - h * 0.42f, cy - h * 0.42f), Size(h * 0.84f, h * 0.84f), style = st)
        }
        Sport.AMERICAN_FOOTBALL -> {
            val w = size.width * 0.66f; val h = size.height * 0.56f
            val l = cx - w / 2; val t = cy - h / 2
            drawRect(c, Offset(l, t), Size(w, h), style = st)
            for (i in 1..9) drawLine(c, Offset(l + w * i / 10f, t), Offset(l + w * i / 10f, t + h), st.width * (if (i == 5) 1.6f else 1f))
        }
        Sport.ICE_HOCKEY -> {
            val w = size.width * 0.64f; val h = size.height * 0.6f
            drawRoundRect(c, Offset(cx - w / 2, cy - h / 2), Size(w, h), androidx.compose.ui.geometry.CornerRadius(h * 0.3f), style = st)
            drawLine(c, Offset(cx, cy - h / 2), Offset(cx, cy + h / 2), st.width)
            drawCircle(c, radius = h * 0.16f, center = Offset(cx, cy), style = st)
            listOf(-0.3f, 0.3f).forEach { dx -> listOf(-0.22f, 0.22f).forEach { dy -> drawCircle(c, radius = h * 0.1f, center = Offset(cx + w * dx, cy + h * dy), style = st) } }
        }
        else -> drawCircle(c, radius = size.height * 0.3f, center = Offset(cx, cy), style = st)
    }
}
