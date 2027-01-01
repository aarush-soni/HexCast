package com.hexrush.hexcast

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import android.app.DatePickerDialog as AndroidDatePickerDialog
import android.app.TimePickerDialog as AndroidTimePickerDialog
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale

private val Background = Color(0xFF0D0D12)
private val Crimson = Color(0xFFE51E46)
private val Panel = Color(0xFF191920)
private val Muted = Color(0xFF9999A5)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LiveGuard.restoreIfPending(this)

        val youtubeAuthManager = YouTubeAuthManager(this)
        val scheduler = StreamScheduler(this, youtubeAuthManager)
        val streamPrefs = StreamPrefs(this)
        scheduler.streamPrefs = streamPrefs

        setContent {
            HexCastApp(youtubeAuthManager, scheduler, streamPrefs)
        }
    }
}

@Composable
fun HexCastApp(
    youtubeAuthManager: YouTubeAuthManager,
    scheduler: StreamScheduler,
    streamPrefs: StreamPrefs
) {
    var currentScreen by remember { mutableStateOf("Home") }

    // Lives here so the permission popups survive this screen changing.
    val startCapture = rememberCaptureStarter(streamPrefs)

    // Remember the channel name so screensavers can use it.
    val channelTitle = youtubeAuthManager.channel?.title
    LaunchedEffect(channelTitle) {
        if (channelTitle != null) streamPrefs.updateChannelName(channelTitle)
    }

    var showSplash by rememberSaveable { mutableStateOf(true) }

    val appContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { Updater.checkOnStart(appContext) }

    HexTheme {
        UpdateDialog()
        Box(Modifier.fillMaxSize().background(HxBg)) {
            Scaffold(
                containerColor = HxBg,
                contentColor = Color.White,
                bottomBar = {
                    HexNavBar(currentScreen) { currentScreen = it }
                }
            ) { padding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) {
                    AnimatedContent(
                        targetState = currentScreen,
                        transitionSpec = {
                            (fadeIn(tween(260)) +
                                slideInVertically(tween(260)) { it / 28 }) togetherWith
                                fadeOut(tween(120))
                        },
                        label = "screens"
                    ) { screen ->
                        when (screen) {
                            "Home" -> HomeScreen(
                                youtubeAuthManager = youtubeAuthManager,
                                streamPrefs = streamPrefs,
                                scheduler = scheduler,
                                onNavigate = { currentScreen = it }
                            )
                            "Schedule" -> ScheduleScreen(
                                youtubeAuthManager, scheduler,
                                onNavigate = { currentScreen = it }
                            )
                            "Studio" -> StudioScreen(
                                streamPrefs, scheduler, startCapture
                            )
                            "Settings" -> SettingsScreen(
                                youtubeAuthManager, streamPrefs,
                                onNavigate = { currentScreen = it }
                            )
                            "Voice" -> VoiceScreen()
                            "Guide" -> HowToScreen(
                                onBack = { currentScreen = "Home" }
                            )
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = showSplash,
                enter = EnterTransition.None,
                exit = fadeOut(tween(500))
            ) {
                HexSplash { showSplash = false }
            }
        }
    }
}

@Composable
private fun ShortcutTile(
    icon: String,
    title: String,
    sub: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(HxPanel)
            .border(1.dp, HxLine, RoundedCornerShape(18.dp))
            .clickable { onClick() }
            .padding(14.dp)
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(HxCrimson.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            NavIcon(icon, HxCrimson, Modifier.size(22.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Text(sub, color = HxMuted, fontSize = 11.sp, lineHeight = 14.sp)
    }
}

@Composable
fun HomeScreen(
    youtubeAuthManager: YouTubeAuthManager,
    streamPrefs: StreamPrefs,
    scheduler: StreamScheduler,
    onNavigate: (String) -> Unit
) {
    val tick = rememberTick()
    val live = CaptureState.live
    val busy = live

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Header
        Row(verticalAlignment = Alignment.CenterVertically) {
            HexLogo(48.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                val firstName = youtubeAuthManager.channel?.title
                    ?.trim()?.split(" ")?.firstOrNull { it.isNotBlank() }
                Text(
                    "Hey ${firstName ?: "there"} \uD83D\uDC4B\uD83C\uDFFB",
                    fontSize = 25.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    "Ready when you are.",
                    color = HxMuted,
                    fontSize = 13.sp
                )
            }
            StatusPill(
                if (live) "LIVE" else "OFFLINE",
                if (live) HxCrimson else HxMuted
            )
        }

        val anyConnected = youtubeAuthManager.accessToken != null ||
            streamPrefs.twitchLogin != null ||
            streamPrefs.kickLogin != null ||
            streamPrefs.destinations.isNotEmpty()
        if (!anyConnected || streamPrefs.showGuideCard) {
            GettingStartedCard(
                anyConnected = anyConnected,
                onSettings = { onNavigate("Settings") },
                onStudio = { onNavigate("Studio") },
                onGuide = { onNavigate("Guide") }
            )
        }

        // Hero status card
        val heroShape = RoundedCornerShape(26.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(heroShape)
                .background(
                    if (busy) Brush.linearGradient(
                        listOf(HxCrimsonDeep, HxCrimson.copy(alpha = 0.75f))
                    ) else Brush.linearGradient(
                        listOf(HxPanel2, HxPanel)
                    )
                )
                .border(
                    1.dp,
                    if (busy) HxCrimson else HxLine,
                    heroShape
                )
                .padding(20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (busy) PulseDot(Color.White, 10.dp)
                else Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(HxGreen)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    if (live) "ON AIR" else "READY",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    color = if (busy) Color.White else HxMuted
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (live) "You're live"
                else "Not live",
                fontSize = 30.sp,
                fontWeight = FontWeight.ExtraBold
            )
            val st = CaptureState.stats
            Text(
                if (busy && st != null) st
                else if (busy) "Starting up..."
                else "No active broadcast. Open the Studio to go live.",
                color = if (busy) Color.White.copy(alpha = 0.85f) else HxMuted,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { onNavigate("Studio") },
                    modifier = Modifier.weight(1f).height(48.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (busy) Color.White else HxCrimson,
                        contentColor = if (busy) HxCrimsonDeep else Color.White
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        if (busy) "OPEN CONTROLS" else "OPEN STUDIO",
                        fontWeight = FontWeight.Bold
                    )
                }
                if (!busy) {
                    OutlinedButton(
                        onClick = { onNavigate("Schedule") },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp, HxLine
                        )
                    ) {
                        Text(
                            "SCHEDULE",
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Next scheduled stream
        val upcoming = scheduler.upcoming
        val next = upcoming.filter { it.startTime != null }
            .minByOrNull { it.startTime!! } ?: upcoming.firstOrNull()
        PanelCard {
            SectionLabel("Next stream")
            Spacer(Modifier.height(12.dp))
            if (next == null) {
                Text(
                    "Nothing scheduled",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Plan your next broadcast and it will show up here.",
                    color = HxMuted,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = { onNavigate("Schedule") }) {
                    Text(
                        "SCHEDULE A STREAM",
                        color = HxCrimson,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            next.title,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2
                        )
                        Text(
                            formatStart(next.startTime),
                            color = HxMuted,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    // tick makes the countdown refresh
                    StatusPill(
                        countdownText(next.startTime) +
                            if (tick < 0) "" else "",
                        HxAmber
                    )
                }
                if (!LiveSession.busy && !CaptureState.recording) {
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = {
                            LiveSession.armed = next
                            onNavigate("Studio")
                        },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HxCrimson
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("GO LIVE NOW", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // YouTube
        PanelCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionLabel("YouTube") }
                val ch = youtubeAuthManager.channel
                StatusPill(
                    if (ch != null) "CONNECTED" else "NOT CONNECTED",
                    if (ch != null) HxGreen else HxMuted
                )
            }
            Spacer(Modifier.height(12.dp))
            val channel = youtubeAuthManager.channel
            if (channel == null) {
                Text(
                    "Connect YouTube in Settings to see your channel stats.",
                    color = HxMuted,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = { onNavigate("Settings") },
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HxCrimson
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("GO TO SETTINGS", fontWeight = FontWeight.Bold)
                }
            } else {
                Text(
                    channel.title,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Subscribers", channel.subscribers, Modifier.weight(1f))
                    StatTile("Videos", channel.videos, Modifier.weight(1f))
                    StatTile("Views", channel.views, Modifier.weight(1f))
                }
            }
        }

        TwitchChannelCard(streamPrefs, onNavigate)
        KickChannelCard(streamPrefs, onNavigate)

        // Shortcuts
        SectionLabel("Quick access")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShortcutTile(
                "Schedule", "Schedule", "Plan a new broadcast",
                Modifier.weight(1f)
            ) { onNavigate("Schedule") }
            ShortcutTile(
                "Studio", "Go live", "Stream to your channels",
                Modifier.weight(1f)
            ) { onNavigate("Studio") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShortcutTile(
                "Audio", "Audio & overlays", "Mixer, chat, overlays",
                Modifier.weight(1f)
            ) { onNavigate("Studio") }
            ShortcutTile(
                "Settings", "Platforms", "YouTube, Twitch, Kick",
                Modifier.weight(1f)
            ) { onNavigate("Settings") }
        }

        Text(
            "HEXCAST • VERSION ${Updater.installedVersion(androidx.compose.ui.platform.LocalContext.current)}",
            color = HxMuted,
            fontSize = 11.sp,
            letterSpacing = 1.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
    }
}

private val startFormatter =
    DateTimeFormatter.ofPattern("EEE, d MMM yyyy, h:mm a")

private fun formatStart(start: Instant?): String =
    if (start == null) "No start time"
    else startFormatter.format(start.atZone(ZoneId.systemDefault()))

@Composable
fun ScheduleScreen(
    youtubeAuthManager: YouTubeAuthManager,
    scheduler: StreamScheduler,
    onNavigate: (String) -> Unit
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()

    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var game by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var visibility by remember { mutableStateOf("Public") }
    var startDate by remember { mutableStateOf<LocalDate?>(null) }
    var startTime by remember { mutableStateOf<LocalTime?>(null) }
    var thumbUri by remember { mutableStateOf<Uri?>(null) }
    var playlistChoice by remember { mutableStateOf("none") }
    var newPlaylistName by remember { mutableStateOf("") }
    var playlistMenu by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<ScheduledStream?>(null) }
    var editing by remember { mutableStateOf<ScheduledStream?>(null) }

    val connected = youtubeAuthManager.accessToken != null

    fun resetForm() {
        title = ""
        description = ""
        game = ""
        tags = ""
        visibility = "Public"
        startDate = null
        startTime = null
        thumbUri = null
        playlistChoice = "none"
        newPlaylistName = ""
        formError = null
        editing = null
    }

    LaunchedEffect(youtubeAuthManager.accessToken) {
        if (youtubeAuthManager.accessToken != null) {
            scheduler.refresh()
            scheduler.loadPlaylists()
        }
    }

    // Clears the form after a stream is created or edited successfully.
    LaunchedEffect(scheduler.completedCount) {
        if (scheduler.completedCount > 0) {
            resetForm()
        }
    }

    val thumbPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            thumbUri = uri
        }
    }

    val thumbBitmap = remember(thumbUri) {
        thumbUri?.let { u ->
            ImageUtil.loadScaled(context, u, 800)?.asImageBitmap()
        }
    }

    fun pickDate() {
        val base = startDate ?: LocalDate.now()
        AndroidDatePickerDialog(
            context,
            { _, y, m, d -> startDate = LocalDate.of(y, m + 1, d) },
            base.year,
            base.monthValue - 1,
            base.dayOfMonth
        ).show()
    }

    fun pickTime() {
        val base = startTime ?: LocalTime.now()
        AndroidTimePickerDialog(
            context,
            { _, h, min -> startTime = LocalTime.of(h, min) },
            base.hour,
            base.minute,
            false
        ).show()
    }

    fun startEditing(stream: ScheduledStream) {
        resetForm()
        editing = stream
        title = stream.title
        description = stream.description
        visibility = stream.privacy.replaceFirstChar { it.uppercase() }
        val local = stream.startTime?.atZone(ZoneId.systemDefault())
        startDate = local?.toLocalDate()
        startTime = local?.toLocalTime()?.withSecond(0)?.withNano(0)
        scheduler.fetchTags(stream.id) { loaded ->
            tags = loaded.joinToString(", ")
        }
        scope.launch { scrollState.animateScrollTo(0) }
    }

    fun submit() {
        val date = startDate
        val time = startTime

        if (title.isBlank()) {
            formError = "Enter a stream title."
            return
        }
        if (date == null || time == null) {
            formError = "Pick a date and a time."
            return
        }

        val start = ZonedDateTime.of(date, time, ZoneId.systemDefault())
            .toInstant()
        if (start.isBefore(Instant.now().plusSeconds(60))) {
            formError = "Start time must be in the future."
            return
        }

        formError = null

        val tagList = (tags.split(",").map { it.trim() } + game.trim())
            .filter { it.isNotEmpty() }
            .distinct()

        val playlistId =
            if (playlistChoice != "none" && playlistChoice != "new")
                playlistChoice
            else
                null

        val current = editing
        if (current == null) {
            scheduler.create(
                title.trim(),
                description.trim(),
                visibility.lowercase(),
                start,
                tagList,
                thumbUri,
                playlistId
            )
        } else {
            scheduler.update(
                current.id,
                title.trim(),
                description.trim(),
                visibility.lowercase(),
                start,
                tagList,
                thumbUri,
                playlistId
            )
        }
    }

    val target = deleteTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete scheduled stream?") },
            text = { Text(target.title) },
            confirmButton = {
                TextButton(onClick = {
                    if (editing?.id == target.id) resetForm()
                    scheduler.delete(target.id)
                    deleteTarget = null
                }) {
                    Text("DELETE", color = Crimson)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("CANCEL")
                }
            }
        )
    }

    val playlistLabel = when (playlistChoice) {
        "none" -> if (editing == null) "No playlist" else "Don't change playlist"
        "new" -> "Create a new playlist"
        else -> scheduler.playlists
            .firstOrNull { it.id == playlistChoice }?.title ?: "Playlist"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        PageTitle(
            if (editing == null) "Schedule Stream" else "Edit Stream",
            if (editing == null) "Prepare your next broadcast."
            else "Change the details, then save."
        )

        LiveStatusCard(scheduler)

        PanelCard {
            Text(
                if (editing == null) "BROADCAST DETAILS"
                else "EDITING: ${editing?.title}",
                color = Crimson,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(15.dp))

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Stream title") },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Description") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3
            )
            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = game,
                onValueChange = { game = it },
                label = { Text("Game name (added as a tag)") },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = tags,
                onValueChange = { tags = it },
                label = { Text("Tags (comma separated)") },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(15.dp))

            Text("THUMBNAIL", color = Muted)
            Spacer(Modifier.height(6.dp))
            if (thumbBitmap != null) {
                Image(
                    bitmap = thumbBitmap,
                    contentDescription = "Thumbnail preview",
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Crop
                )
                Spacer(Modifier.height(6.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { thumbPicker.launch("image/*") },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        if (thumbBitmap == null) "Choose thumbnail"
                        else "Change"
                    )
                }
                if (thumbBitmap != null) {
                    OutlinedButton(
                        onClick = { thumbUri = null },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Remove")
                    }
                }
            }
            Text(
                if (editing == null)
                    "Cropped to 16:9 (1280x720). YouTube only accepts " +
                        "custom thumbnails on verified channels."
                else
                    "Leave empty to keep the current thumbnail.",
                color = Muted,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(15.dp))

            Text("PLAYLIST", color = Muted)
            Spacer(Modifier.height(6.dp))
            Box {
                OutlinedButton(
                    onClick = { playlistMenu = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(playlistLabel)
                }
                DropdownMenu(
                    expanded = playlistMenu,
                    onDismissRequest = { playlistMenu = false }
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (editing == null) "No playlist"
                                else "Don't change playlist"
                            )
                        },
                        onClick = {
                            playlistChoice = "none"
                            playlistMenu = false
                        }
                    )
                    scheduler.playlists.forEach { playlist ->
                        DropdownMenuItem(
                            text = { Text(playlist.title) },
                            onClick = {
                                playlistChoice = playlist.id
                                playlistMenu = false
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("+ Create a new playlist") },
                        onClick = {
                            playlistChoice = "new"
                            playlistMenu = false
                        }
                    )
                }
            }
            if (playlistChoice == "new") {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    label = { Text("New playlist name") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        scheduler.createPlaylist(
                            newPlaylistName.trim(),
                            visibility.lowercase()
                        ) { created ->
                            playlistChoice = created.id
                            newPlaylistName = ""
                        }
                    },
                    enabled = connected && !scheduler.loading &&
                        newPlaylistName.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("CREATE PLAYLIST")
                }
                Text(
                    "The playlist gets the same visibility as the stream " +
                        "and is selected for you once created.",
                    color = Muted,
                    fontSize = 11.sp
                )
            }
            Spacer(Modifier.height(15.dp))

            Text("START", color = Muted)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { pickDate() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        startDate?.format(
                            DateTimeFormatter.ofPattern("d MMM yyyy")
                        ) ?: "Pick date"
                    )
                }
                OutlinedButton(
                    onClick = { pickTime() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        startTime?.format(
                            DateTimeFormatter.ofPattern("h:mm a")
                        ) ?: "Pick time"
                    )
                }
            }
            Spacer(Modifier.height(15.dp))

            Text("VISIBILITY", color = Muted)
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf("Public", "Unlisted", "Private").forEach {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = visibility == it,
                            onClick = { visibility = it }
                        )
                        Text(it, fontSize = 11.sp)
                    }
                }
            }
        }

        val error = formError
        if (error != null) {
            Text(error, color = Crimson, fontSize = 13.sp)
        }

        val info = scheduler.message
        if (info != null) {
            Text(info, color = Muted, fontSize = 13.sp)
        }

        Button(
            onClick = { submit() },
            enabled = connected && !scheduler.loading,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = Crimson
            ),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(
                when {
                    scheduler.loading -> "WORKING..."
                    editing == null -> "SCHEDULE STREAM"
                    else -> "SAVE CHANGES"
                },
                fontWeight = FontWeight.Bold
            )
        }

        if (editing != null) {
            OutlinedButton(
                onClick = { resetForm() },
                enabled = !scheduler.loading,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("CANCEL EDIT")
            }
        }

        if (!connected) {
            Text(
                "Connect YouTube in Settings to schedule streams.",
                color = Muted,
                fontSize = 12.sp
            )
        }

        PanelCard {
            Text("UPCOMING STREAMS", color = Crimson,
                fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))

            if (!connected) {
                Text(
                    "Connect YouTube in Settings to see your streams.",
                    color = Muted,
                    fontSize = 13.sp
                )
            } else if (scheduler.upcoming.isEmpty()) {
                Text(
                    if (scheduler.loading) "Loading..."
                    else "No upcoming streams.",
                    color = Muted,
                    fontSize = 13.sp
                )
            } else {
                val tick = rememberTick()
                scheduler.upcoming.forEach { stream ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(HxPanel2)
                            .clickable { startEditing(stream) }
                            .padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stream.title,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                maxLines = 2,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            StatusPill(
                                countdownText(stream.startTime) +
                                    if (tick < 0) "" else "",
                                HxAmber
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            formatStart(stream.startTime) + "  •  " +
                                stream.privacy,
                            color = Muted,
                            fontSize = 12.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!LiveSession.busy && !CaptureState.recording) {
                                Button(
                                    onClick = {
                                        LiveSession.armed = stream
                                        onNavigate("Studio")
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Crimson
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(
                                        horizontal = 16.dp, vertical = 6.dp
                                    )
                                ) {
                                    Text(
                                        "GO LIVE", fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            TextButton(onClick = { startEditing(stream) }) {
                                Text("EDIT", color = Crimson, fontSize = 12.sp)
                            }
                            TextButton(onClick = { deleteTarget = stream }) {
                                Text("DELETE", color = Muted, fontSize = 12.sp)
                            }
                        }
                    }
                }
                Text(
                    "Tap a stream to edit it.",
                    color = Muted,
                    fontSize = 11.sp
                )
            }

            if (connected) {
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = { scheduler.refresh() },
                    enabled = !scheduler.loading
                ) {
                    Text("REFRESH", color = Crimson)
                }
            }
        }

        PastStreamsCard(scheduler, connected)
    }
}

// Full-screen preview of what viewers will see during a pause or break.
@Composable
fun ScreensaverOverlay(
    heading: String,
    subtitle: String,
    image: ImageBitmap?,
    onClose: () -> Unit
) {
    var remaining by remember { mutableStateOf(10) }

    LaunchedEffect(Unit) {
        for (i in 10 downTo 1) {
            remaining = i
            delay(1000)
        }
        onClose()
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable { onClose() },
            contentAlignment = Alignment.Center
        ) {
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = "Screensaver",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "HEXCAST",
                        color = Crimson,
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 6.sp
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        heading,
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(subtitle, color = Muted, fontSize = 14.sp)
                }
            }

            Text(
                "Preview closes in ${remaining}s  |  tap to close",
                color = Color.White,
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 24.dp)
                    .background(
                        Color.Black.copy(alpha = 0.55f),
                        RoundedCornerShape(8.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
    }
}

@Composable
fun StudioScreen(
    streamPrefs: StreamPrefs,
    scheduler: StreamScheduler,
    startCapture: (CaptureRequest) -> Unit
) {
    val context = LocalContext.current

    var saverNote by remember { mutableStateOf<String?>(null) }
    var previewKind by remember { mutableStateOf<String?>(null) }
    var pickKind by remember { mutableStateOf("start") }

    val saverPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val ok = streamPrefs.saveSaver(pickKind, uri)
            saverNote =
                if (ok) "Screensaver saved." else "Could not use that image."
        }
    }

    var musicSlot by remember { mutableStateOf("all") }
    var musicNote by remember { mutableStateOf<String?>(null) }
    val musicPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val ok = streamPrefs.saveMusic(musicSlot, uri)
            musicNote =
                if (ok) "Music saved."
                else "Could not play that file. Try an MP3 or M4A."
        }
    }

    val shownKind = previewKind
    if (shownKind != null) {
        val big = remember(
            shownKind,
            streamPrefs.saverPath(shownKind),
            streamPrefs.channelName
        ) {
            buildSaverBitmap(context, shownKind, 1280, 720).asImageBitmap()
        }
        ScreensaverOverlay(
            heading = "",
            subtitle = "",
            image = big,
            onClose = { previewKind = null }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        PageTitle("Studio", "Your broadcast control room.")
        LiveQualityCard()

        val armedStream = LiveSession.armed
        if (LiveSession.busy || LiveSession.message != null) {
            LiveStatusCard(scheduler)
        } else if (armedStream != null) {
            ArmedStreamCard(armedStream, scheduler, streamPrefs, startCapture)
        } else {
            PanelCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SectionLabel("Broadcast status") }
                    StatusPill(
                        if (CaptureState.live) "LIVE"
                        else "IDLE",
                        if (CaptureState.live)
                            HxCrimson else HxMuted
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    if (CaptureState.live) "You're live"
                    else "Not Live",
                    fontSize = 25.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    "To go live on a scheduled stream, press GO LIVE next " +
                        "to it on the Schedule tab.",
                    color = Muted, fontSize = 12.sp
                )
            }
        }

        CaptureCard(streamPrefs)

        PanelCard {
            Text("STREAM QUALITY", color = Crimson,
                fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                if (CaptureState.recording)
                    "Locked while capturing. Stop first to change these."
                else "Saved on this phone and used for every stream or " +
                    "recording.",
                color = Muted,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(10.dp))

            Text("RESOLUTION", color = Muted)
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf("480p", "720p", "1080p").forEach {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = streamPrefs.resolution == it,
                            onClick = { streamPrefs.updateResolution(it) },
                            enabled = !CaptureState.recording
                        )
                        Text(it, fontSize = 12.sp)
                    }
                }
            }

            Text("VIEWER DELAY (YOUTUBE)", color = Muted)
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf(
                    "normal" to "Normal",
                    "low" to "Low",
                    "ultraLow" to "Ultra-low"
                ).forEach { (value, label) ->
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = streamPrefs.latency == value,
                            onClick = { streamPrefs.updateLatency(value) },
                            enabled = !LiveSession.busy
                        )
                        Text(label, fontSize = 12.sp)
                    }
                }
            }
            Text(
                "Lower delay means chat and the stream feel closer to " +
                    "real time, but playback may buffer more on weak " +
                    "connections. Applies to streams started with GO LIVE " +
                    "from the Schedule tab.",
                color = Muted,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))

            Text("CHAT REFRESH (OVERLAY)", color = Muted)
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf(
                    "fast" to "Fast",
                    "normal" to "Normal",
                    "saver" to "Saver"
                ).forEach { (value, label) ->
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = streamPrefs.chatSpeed == value,
                            onClick = { streamPrefs.updateChatSpeed(value) }
                        )
                        Text(label, fontSize = 12.sp)
                    }
                }
            }
            Text(
                "Fast shows messages as soon as YouTube allows (every " +
                    "few seconds) but uses your daily YouTube quota " +
                    "quicker. Normal and Saver check less often.",
                color = Muted,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))

            Text("FRAME RATE", color = Muted)
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf(30, 60).forEach {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = streamPrefs.fps == it,
                            onClick = { streamPrefs.updateFps(it) },
                            enabled = !CaptureState.recording
                        )
                        Text("$it fps", fontSize = 12.sp)
                    }
                }
            }
        }

        LiveTargetsCard()
        PreflightCard()
        DestinationSwitches(streamPrefs)
        OnStreamCard()

        PanelCard {
            Text("SCREENSAVERS", color = Crimson,
                fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "HexCast makes these from your channel name until you add " +
                    "your own. A live stream starts on the STARTING screen. " +
                    "Use the SAVER tab on the overlay to pause (shows the " +
                    "PAUSE screen). END STREAM shows the ENDING screen for " +
                    "5 seconds, then stops.",
                color = Muted,
                fontSize = 11.sp
            )

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = streamPrefs.startOnSaver,
                    onCheckedChange = { streamPrefs.updateStartOnSaver(it) },
                    enabled = !CaptureState.recording
                )
                Text("  Start live streams on the STARTING screen",
                    fontSize = 13.sp)
            }

            listOf(
                "start" to "STARTING SCREEN",
                "pause" to "PAUSE SCREEN",
                "end" to "ENDING SCREEN"
            ).forEach { (kind, title) ->
                val path = streamPrefs.saverPath(kind)
                val preview = remember(path, streamPrefs.channelName) {
                    buildSaverBitmap(context, kind, 640, 360).asImageBitmap()
                }
                Spacer(Modifier.height(14.dp))
                Text(title, color = Muted)
                Spacer(Modifier.height(6.dp))
                Image(
                    bitmap = preview,
                    contentDescription = title,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Crop
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            pickKind = kind
                            saverPicker.launch("image/*")
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) {
                        Text(
                            if (path == null) "Choose image" else "Change",
                            fontSize = 12.sp
                        )
                    }
                    if (path != null) {
                        OutlinedButton(
                            onClick = {
                                streamPrefs.clearSaver(kind)
                                saverNote = null
                            },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) {
                            Text("Use automatic", fontSize = 12.sp)
                        }
                    }
                    Button(
                        onClick = { previewKind = kind },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Crimson
                        ),
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) {
                        Text("Preview", fontSize = 12.sp)
                    }
                }
            }

            val note = saverNote
            if (note != null) {
                Spacer(Modifier.height(8.dp))
                Text(note, color = Muted, fontSize = 12.sp)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Pick 16:9 images for horizontal streams or 9:16 for " +
                    "vertical. They are cropped to fit.",
                color = Muted,
                fontSize = 11.sp
            )
        }

        PanelCard {
            Text("SCREENSAVER MUSIC", color = Crimson,
                fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Music plays (and loops) only while a screensaver is " +
                    "showing, and fades out when your screen comes back. " +
                    "Use music you have the rights to, or YouTube may " +
                    "mute or flag your stream.",
                color = Muted,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = streamPrefs.musicShared,
                    onCheckedChange = { streamPrefs.updateMusicShared(it) },
                    enabled = !CaptureState.recording
                )
                Text("  Use the same music for all three screensavers",
                    fontSize = 13.sp)
            }

            val slots =
                if (streamPrefs.musicShared) listOf("all" to "ALL SCREENSAVERS")
                else listOf(
                    "start" to "STARTING SCREEN",
                    "pause" to "PAUSE SCREEN",
                    "end" to "ENDING SCREEN"
                )
            slots.forEach { (slot, title) ->
                val name = streamPrefs.musicNames[slot]
                Spacer(Modifier.height(12.dp))
                Text(title, color = Muted)
                Text(
                    name ?: "No music",
                    fontSize = 13.sp,
                    maxLines = 1
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            musicSlot = slot
                            musicPicker.launch("audio/*")
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !CaptureState.recording,
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) {
                        Text(
                            if (name == null) "Choose music" else "Change",
                            fontSize = 12.sp
                        )
                    }
                    if (name != null) {
                        OutlinedButton(
                            onClick = {
                                streamPrefs.clearMusic(slot)
                                musicNote = null
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !CaptureState.recording,
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) {
                            Text("Remove", fontSize = 12.sp)
                        }
                    }
                }
            }
            val mNote = musicNote
            if (mNote != null) {
                Spacer(Modifier.height(8.dp))
                Text(mNote, color = Muted, fontSize = 12.sp)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Change the music volume from the AUDIO tab on the " +
                    "overlay while streaming.",
                color = Muted,
                fontSize = 11.sp
            )
        }

        PanelCard {
            Text("AUDIO MIXER", color = Crimson,
                fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Works while capturing, and changes apply instantly. Use " +
                    "headphones so your mic doesn't also pick up the game " +
                    "from the speaker.",
                color = Muted,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = streamPrefs.excludeYoutube,
                    onCheckedChange = { streamPrefs.updateExcludeYoutube(it) },
                    enabled = !CaptureState.recording
                )
                Text("  Don't capture the YouTube app's sound", fontSize = 13.sp)
            }
            Text(
                "Stops an echo loop if you watch your own stream in the " +
                    "YouTube app on this phone. Turn off only if you want " +
                    "YouTube videos in your stream.",
                color = Muted,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(12.dp))

            AudioChannelRow(
                label = "Game audio",
                volume = CaptureState.gameVolume,
                onVolume = { CaptureState.gameVolume = it },
                muted = CaptureState.gameMuted,
                onMuted = { CaptureState.gameMuted = it },
                level = CaptureState.gameLevel
            )

            Spacer(Modifier.height(18.dp))

            MicSourcePicker()

            AudioChannelRow(
                label = "Microphone",
                volume = CaptureState.micVolume,
                onVolume = { CaptureState.micVolume = it },
                muted = CaptureState.micMuted,
                onMuted = { CaptureState.micMuted = it },
                level = CaptureState.micLevel
            )

            Spacer(Modifier.height(18.dp))

            AudioChannelRow(
                label = "Friends (voice chat)",
                volume = CaptureState.friendsVolume,
                onVolume = { CaptureState.friendsVolume = it },
                muted = CaptureState.friendsMuted,
                onMuted = { CaptureState.friendsMuted = it },
                level = CaptureState.friendsLevel
            )
            Text(
                "Your friends' voices from the Voice tab. They only " +
                    "appear here while you are in a voice room.",
                color = Muted,
                fontSize = 11.sp
            )
        }

        PanelCard {
            Text("CAPTURE SOURCES", color = Crimson,
                fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(
                "Screen capture: " +
                    if (CaptureState.recording) "Active" else "Idle",
                color = Muted
            )
        }
    }
}

@Composable
fun SettingsScreen(
    youtubeAuthManager: YouTubeAuthManager,
    streamPrefs: StreamPrefs,
    onNavigate: (String) -> Unit = {}
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        PageTitle("Settings", "Configure your HexCast experience.")
        PanelCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { SectionLabel("YouTube account") }
        StatusPill(
            if (youtubeAuthManager.accessToken != null) "CONNECTED"
            else "NOT CONNECTED",
            if (youtubeAuthManager.accessToken != null) HxGreen else HxMuted
        )
    }

    Spacer(Modifier.height(12.dp))

    Text(
        youtubeAuthManager.status,
        color = Muted,
        fontSize = 13.sp
    )

    Spacer(Modifier.height(15.dp))


Button(
    onClick = {
        if (youtubeAuthManager.accessToken != null) {
            youtubeAuthManager.disconnect()
        } else {
            youtubeAuthManager.connect()
        }
    },
    modifier = Modifier.fillMaxWidth(),
    enabled = youtubeAuthManager.status != "Connecting..." &&
              youtubeAuthManager.status != "Disconnecting...",
    colors = ButtonDefaults.buttonColors(
        containerColor = Crimson
    ),
    shape = RoundedCornerShape(12.dp)
) {
    Text(
        if (youtubeAuthManager.accessToken != null)
            "DISCONNECT YOUTUBE"
        else
            "CONNECT YOUTUBE",
        fontWeight = FontWeight.Bold
    )
}

}
        PanelCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HexLogo(56.dp)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(
                        "HexCast",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 20.sp
                    )
                    Text("Version ${Updater.installedVersion(ctx)}", color = Muted, fontSize = 12.sp)
                    Text(
                        "com.hexrush.hexcast", color = Muted,
                        fontSize = 11.sp
                    )
                }
            }
        }

        MultistreamCard(streamPrefs, title = "OTHER PLATFORMS (TWITCH, KICK)")

        LiveGuardCard()

        A11yMicCard()

        PanelCard {
            SectionLabel("Help and updates")
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = { onNavigate("Guide") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) { Text("HOW TO USE HEXCAST") }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { Updater.check(ctx, manual = true) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) { Text("CHECK FOR UPDATES") }
            Text(
                when (Updater.state) {
                    "checking" -> "Checking..."
                    "latest" -> "You have the latest version."
                    "failed" -> "Could not check. Try again later."
                    "update" -> "A new version is available."
                    else -> ""
                },
                color = Muted, fontSize = 12.sp
            )
        }

        PanelCard {
            SectionLabel("About")
            Spacer(Modifier.height(10.dp))
            Text("Your stream. Your control.", fontWeight = FontWeight.Bold)
            Text("Built for Hex.", color = Muted)
        }
    }
}


@Composable
fun TwitchChannelCard(
    streamPrefs: StreamPrefs,
    onNavigate: (String) -> Unit
) {
    val connected = streamPrefs.twitchLogin != null
    androidx.compose.runtime.LaunchedEffect(connected) {
        if (connected) TwitchDash.refresh(streamPrefs)
    }

    PanelCard {
        Text(
            "YOUR TWITCH CHANNEL",
            color = Muted,
            fontSize = 12.sp,
            letterSpacing = 2.sp
        )
        Spacer(Modifier.height(12.dp))

        val st = TwitchDash.stats
        if (!connected) {
            Text(
                "Not connected",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Connect Twitch in Settings to see your channel stats.",
                color = Muted,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { onNavigate("Settings") },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Crimson),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("GO TO SETTINGS", fontWeight = FontWeight.Bold)
            }
        } else if (st == null) {
            Text(
                streamPrefs.twitchLogin ?: "Twitch",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                TwitchDash.error
                    ?: if (TwitchDash.loading) "Loading..." else "No data yet.",
                color = Muted,
                fontSize = 13.sp
            )
        } else {
            Text(st.name, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                when (st.kind) {
                    "partner" -> "Twitch Partner"
                    "affiliate" -> "Twitch Affiliate"
                    else -> "Twitch streamer"
                },
                color = Muted,
                fontSize = 12.sp
            )
            Spacer(Modifier.height(10.dp))
            Text(
                if (st.live) "LIVE" else "Offline",
                color = if (st.live) Crimson else Muted,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
            if (st.title.isNotEmpty()) {
                Text(
                    st.title + if (st.game.isNotEmpty()) " • ${st.game}" else "",
                    color = Muted,
                    fontSize = 12.sp,
                    maxLines = 2
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                StatItem("Followers", st.followers?.toString() ?: "-")
                StatItem("Viewers now", if (st.live) st.viewers.toString() else "-")
            }
            if (st.followers == null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Followers need a fresh connection: Settings -> " +
                        "Disconnect, then connect Twitch again.",
                    color = Muted,
                    fontSize = 11.sp
                )
            }
        }

        if (connected) {
            Spacer(Modifier.height(10.dp))
            TextButton(
                onClick = { TwitchDash.refresh(streamPrefs) },
                enabled = !TwitchDash.loading
            ) {
                Text(if (TwitchDash.loading) "Refreshing..." else "Refresh")
            }
        }
    }
}


object KickDash {
    var status by mutableStateOf<KickConnect.Status?>(null)
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)

    fun refresh(prefs: StreamPrefs) {
        if (loading || prefs.kickLogin == null) return
        loading = true
        failed = false
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val r = KickConnect.status(prefs)
            main.post {
                if (r == null) failed = true else status = r
                loading = false
            }
        }.start()
    }
}

@Composable
fun KickChannelCard(
    streamPrefs: StreamPrefs,
    onNavigate: (String) -> Unit
) {
    val connected = streamPrefs.kickLogin != null
    LaunchedEffect(connected) {
        if (connected) KickDash.refresh(streamPrefs)
    }
    val st = KickDash.status

    PanelCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionLabel("Kick") }
            StatusPill(
                if (!connected) "NOT CONNECTED"
                else if (st != null && st.live) "LIVE" else "CONNECTED",
                if (!connected) HxMuted
                else if (st != null && st.live) HxCrimson else HxGreen
            )
        }
        Spacer(Modifier.height(12.dp))
        if (!connected) {
            Text(
                "Connect Kick in Settings to see your channel here.",
                color = HxMuted,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { onNavigate("Settings") },
                modifier = Modifier.fillMaxWidth().height(46.dp),
                colors = ButtonDefaults.buttonColors(containerColor = HxCrimson),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("GO TO SETTINGS", fontWeight = FontWeight.Bold)
            }
        } else {
            Text(
                streamPrefs.kickLogin ?: "Kick",
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold
            )
            if (st != null && st.live && st.title.isNotEmpty()) {
                Text(
                    st.title + if (st.category.isNotEmpty())
                        " • ${st.category}" else "",
                    color = HxMuted,
                    fontSize = 12.sp,
                    maxLines = 2
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(
                    "Viewers now",
                    if (st != null && st.live) st.viewers.toString() else "-",
                    Modifier.weight(1f)
                )
                StatTile(
                    "Status",
                    if (st == null) (if (KickDash.failed) "Error" else "...")
                    else if (st.live) "Live" else "Offline",
                    Modifier.weight(1f)
                )
            }
            if (KickDash.failed) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Could not reach Kick. Try Refresh.",
                    color = HxMuted,
                    fontSize = 11.sp
                )
            }
            TextButton(
                onClick = { KickDash.refresh(streamPrefs) },
                enabled = !KickDash.loading
            ) {
                Text(if (KickDash.loading) "Refreshing..." else "Refresh")
            }
        }
    }
}
