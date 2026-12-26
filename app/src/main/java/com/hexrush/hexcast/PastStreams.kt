package com.hexrush.hexcast

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val pastFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a")
        .withZone(ZoneId.systemDefault())

private fun privacyLabel(p: String): String = when (p) {
    "public" -> "PUBLIC"
    "unlisted" -> "UNLISTED"
    "private" -> "PRIVATE"
    else -> p.uppercase()
}

// Schedule tab: streams that already ended. Play, edit, delete.
@Composable
fun PastStreamsCard(scheduler: StreamScheduler, connected: Boolean) {
    val context = LocalContext.current
    var editing by remember { mutableStateOf<PastStream?>(null) }
    var deleting by remember { mutableStateOf<PastStream?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(connected) {
        if (connected && scheduler.past.isEmpty()) scheduler.loadPast()
    }

    PanelCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { SectionLabel("Previous streams") }
            if (scheduler.pastLoading) {
                Text("Loading...", color = HxMuted, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(10.dp))

        if (!connected) {
            Text(
                "Connect YouTube in Settings to see your previous streams.",
                color = HxMuted, fontSize = 13.sp
            )
        } else if (scheduler.past.isEmpty() && !scheduler.pastLoading) {
            Text(
                if (scheduler.pastNote.isNotBlank()) scheduler.pastNote
                else "No finished streams found yet.",
                color = HxMuted, fontSize = 13.sp
            )
        }

        scheduler.past.forEach { s ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(HxPanel2)
                    .padding(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        s.title,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        maxLines = 2,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    StatusPill(
                        privacyLabel(s.privacy),
                        if (s.privacy == "public") HxGreen else HxMuted
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    (s.startTime?.let { pastFormatter.format(it) } ?: "") +
                        "  •  ${s.views} views",
                    color = HxMuted,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            try {
                                context.startActivity(
                                    Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse(
                                            "https://www.youtube.com/watch?v=${s.id}"
                                        )
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            } catch (e: Exception) {
                                info = "Could not open YouTube."
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HxCrimson
                        ),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(
                            horizontal = 16.dp, vertical = 6.dp
                        )
                    ) {
                        Text(
                            "▶ PLAY", fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    TextButton(onClick = { editing = s }) {
                        Text("EDIT", color = HxCrimson, fontSize = 12.sp)
                    }
                    TextButton(onClick = { deleting = s }) {
                        Text("DELETE", color = HxMuted, fontSize = 12.sp)
                    }
                }
            }
        }

        val note = info
        if (note != null) {
            Text(note, color = HxMuted, fontSize = 12.sp)
        }
        if (connected) {
            TextButton(
                onClick = { scheduler.loadPast() },
                enabled = !scheduler.pastLoading
            ) {
                Text("REFRESH", color = HxCrimson)
            }
        }
    }

    val e = editing
    if (e != null) {
        var title by remember(e.id) { mutableStateOf(e.title) }
        var desc by remember(e.id) { mutableStateOf(e.description) }
        var privacy by remember(e.id) { mutableStateOf(e.privacy) }
        AlertDialog(
            onDismissRequest = { if (!busy) editing = null },
            title = { Text("Edit stream") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Title") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = desc,
                        onValueChange = { desc = it },
                        label = { Text("Description") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                    for (opt in listOf("public", "unlisted", "private")) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { privacy = opt }
                        ) {
                            RadioButton(
                                selected = privacy == opt,
                                onClick = { privacy = opt }
                            )
                            Text(opt.replaceFirstChar { it.uppercase() })
                        }
                    }
                    if (busy) Text("Saving...", color = HxMuted)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && title.isNotBlank(),
                    onClick = {
                        busy = true
                        scheduler.updatePast(e, title.trim(), desc, privacy) { err ->
                            busy = false
                            if (err == null) {
                                editing = null
                                info = "Saved."
                            } else {
                                info = err
                                editing = null
                            }
                        }
                    }
                ) { Text("SAVE", color = HxCrimson) }
            },
            dismissButton = {
                TextButton(
                    enabled = !busy,
                    onClick = { editing = null }
                ) { Text("CANCEL") }
            }
        )
    }

    val d = deleting
    if (d != null) {
        AlertDialog(
            onDismissRequest = { if (!busy) deleting = null },
            title = { Text("Delete this stream?") },
            text = {
                Text(
                    "\"${d.title}\" will be deleted from YouTube, with its " +
                        "recording and chat. This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scheduler.deletePast(d.id) { err ->
                            busy = false
                            deleting = null
                            info = err ?: "Deleted."
                        }
                    }
                ) { Text("DELETE", color = HxCrimson) }
            },
            dismissButton = {
                TextButton(
                    enabled = !busy,
                    onClick = { deleting = null }
                ) { Text("CANCEL") }
            }
        )
    }
}
