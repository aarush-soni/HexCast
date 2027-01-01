package com.hexrush.hexcast

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape

private class Topic(val title: String, val lines: List<String>)

private val topics = listOf(
    Topic(
        "What is HexCast?",
        listOf(
            "HexCast shares your phone screen and your sound live on " +
                "YouTube, Twitch and Kick. You can stream to one of them " +
                "or to all of them at once.",
            "You do not need a computer. Everything happens on this phone."
        )
    ),
    Topic(
        "1. Connect where you want to stream",
        listOf(
            "Open Settings. Connect any one (or all) of YouTube, Twitch " +
                "and Kick. You only need the ones you will use.",
            "YouTube and Twitch: tap CONNECT and sign in. That's it.",
            "Kick: Kick needs an extra step. Either follow the Kick " +
                "steps in Settings, or skip connecting and paste your " +
                "Kick stream address and stream key under \"Other " +
                "stream address\"."
        )
    ),
    Topic(
        "2. Allow what the app needs",
        listOf(
            "\"Display over other apps\": lets the small control bubble " +
                "show on top of your game. Tap GRANT OVERLAY PERMISSION " +
                "in Studio.",
            "Microphone: so people can hear you.",
            "Notifications: lets Android show that the stream is running."
        )
    ),
    Topic(
        "3. Go live",
        listOf(
            "Open Studio. Under \"Where to stream\", switch on the " +
                "places you want. Tap GO LIVE.",
            "Android asks which screen to share. Choose the game or " +
                "your whole screen and accept.",
            "A small bubble appears. Tap it to see your chat, viewer " +
                "count and controls. Tap END STREAM when you are done.",
            "YouTube only: to use a title, description and schedule, " +
                "create the stream on the Schedule tab and use its GO " +
                "LIVE button."
        )
    ),
    Topic(
        "Sound",
        listOf(
            "In Studio you will find the Audio mixer. Game sound and " +
                "your microphone each have a volume slider.",
            "Use headphones. Without them your mic can pick up the game " +
                "and cause an echo.",
            "Choose which microphone to use (phone, wired or Bluetooth) " +
                "in the Audio mixer. It applies the next time you go live."
        )
    ),
    Topic(
        "Mic during game voice chat (experimental)",
        listOf(
            "Some games (BGMI, Free Fire) take over the microphone for their " +
                "voice chat, and then your stream hears silence.",
            "In Settings, open \"Mic during game voice chat\", allow restricted " +
                "settings, then turn HexCast on in Accessibility. HexCast does " +
                "not read your screen.",
            "Test it: go live (or start a test), talk in the game's voice chat " +
                "and watch the mic meter on the bubble. Also ask a teammate if " +
                "they can hear you.",
            "It may not work on every phone or game. Your teammates' voices " +
                "from the game will probably not reach the stream."
        )
    ),
    Topic(
        "Voice chat with friends",
        listOf(
            "Open the Voice tab. Tap CREATE ROOM and send the code to " +
                "your friends. They can join from the Voice tab in " +
                "HexCast or from the free HexVoice app.",
            "Your friends' voices also go into your stream. You set how " +
                "loud they are for viewers in Studio > Audio mixer, on " +
                "the \"Friends\" slider, or from the bubble while live.",
            "Use headphones. Without them your friends come out of the " +
                "speaker and your microphone sends them back as an echo.",
            "Push to talk: friends hear you only while you hold the " +
                "button. Your stream microphone is not affected."
        )
    ),
    Topic(
        "Streaming to several platforms",
        listOf(
            "When you are live on two or more platforms (for example " +
                "YouTube, Twitch and Kick), the Studio tab shows a \"Live on\" " +
                "card. Tap END, then tap again to confirm, to leave one " +
                "platform. The stream keeps going on the others.",
            "The same buttons are in the bubble, under the More tab.",
            "If one platform loses its connection, HexCast now keeps " +
                "streaming on the rest and tells you which one dropped.",
            "END STREAM still ends everything. Ending the last platform " +
                "ends the whole stream."
        )
    ),
    Topic(
        "Before you go live",
        listOf(
            "The Studio tab starts with a quick check: battery, internet, " +
                "floating bubble and microphone. Green is good, orange " +
                "means take a look.",
            "Streaming on mobile data uses a lot of data. Wi-Fi is better.",
            "In Settings turn on \"Hide notifications from the stream\". " +
                "HexCast then switches on Do Not Disturb while you are live, " +
                "so private messages never show on your stream, and turns " +
                "it back off when you end. Android asks you to allow this once."
        )
    ),
    Topic(
        "Screensavers and music",
        listOf(
            "A screensaver is a cover picture shown on the stream, for " +
                "example \"starting soon\" or \"be right back\". Your " +
                "viewers see it instead of your screen.",
            "Add your own pictures and music in Studio. HexCast makes " +
                "a simple one from your channel name if you add none."
        )
    ),
    Topic(
        "Things shown on the video",
        listOf(
            "Studio > On-stream overlays lets you show chat, a timer, " +
                "viewer count and your logo on the video itself. You " +
                "can move and resize them."
        )
    ),
    Topic(
        "Past streams (YouTube)",
        listOf(
            "On the Schedule tab, \"Previous streams\" lists your " +
                "finished YouTube streams. You can play, edit or delete " +
                "them there."
        )
    ),
    Topic(
        "Problems?",
        listOf(
            "Black screen or stream will not start: end the stream, " +
                "open Studio and try again. Make sure the stream key is " +
                "right and your internet is steady.",
            "Stream looks choppy: in Studio, lower the quality " +
                "(720p, 30 fps is the safest).",
            "No sound from the game: some apps block capture. That is " +
                "an Android rule and HexCast cannot get around it.",
            "Chat is not showing: check that the account is connected " +
                "in Settings and that you are live.",
            "After a Twitch or Kick connect, if chat is empty, " +
                "disconnect and connect again once."
        )
    ),
    Topic(
        "Your privacy",
        listOf(
            "HexCast has no account and no server of its own. Your " +
                "sign-ins and stream keys stay on this phone, saved " +
                "encrypted.",
            "The only thing it contacts besides your streaming " +
                "services is GitHub, to look for a new version."
        )
    )
)

@Composable
fun HowToScreen(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        PageTitle("How to use", "Everything you need, step by step.")
        for (t in topics) {
            PanelCard {
                Text(t.title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                for (l in t.lines) {
                    Spacer(Modifier.height(8.dp))
                    Row {
                        Text("•  ", color = HxCrimson)
                        Text(l, color = HxMuted, fontSize = 13.sp)
                    }
                }
            }
        }
        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) { Text("BACK") }
        Spacer(Modifier.height(8.dp))
    }
}

// A short checklist on Home that tells new people what to do first.
@Composable
fun GettingStartedCard(
    anyConnected: Boolean,
    onSettings: () -> Unit,
    onStudio: () -> Unit,
    onGuide: () -> Unit
) {
    PanelCard {
        SectionLabel("Get started")
        Spacer(Modifier.height(8.dp))
        Text(
            if (!anyConnected) "1. Connect YouTube, Twitch or Kick in Settings."
            else "1. Connected. ✓",
            fontSize = 14.sp
        )
        Text("2. Open Studio and choose where to stream.", fontSize = 14.sp)
        Text("3. Tap GO LIVE.", fontSize = 14.sp)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = if (anyConnected) onStudio else onSettings,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = HxCrimson),
                shape = RoundedCornerShape(12.dp)
            ) { Text(if (anyConnected) "OPEN STUDIO" else "CONNECT", fontWeight = FontWeight.Bold) }
            OutlinedButton(
                onClick = onGuide,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) { Text("HOW TO USE") }
        }
    }
}
