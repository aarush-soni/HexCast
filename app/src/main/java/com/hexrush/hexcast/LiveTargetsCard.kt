package com.hexrush.hexcast

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// Shown on Studio while you stream to two or more platforms. Lets you leave
// one platform (for example YouTube) and keep streaming on the others.
@Composable
fun LiveTargetsCard() {
    var confirm by remember { mutableStateOf(-1) }
    LaunchedEffect(confirm) {
        if (confirm >= 0) {
            delay(3000)
            confirm = -1
        }
    }
    val ts = CaptureState.liveTargets
    if (!CaptureState.recording || ts.size < 2) return
    PanelCard {
        SectionLabel("Live on")
        Spacer(Modifier.height(4.dp))
        Text(
            "Streaming to ${ts.size} platforms. END leaves one platform " +
                "only. The others keep going.",
            color = HxMuted, fontSize = 12.sp
        )
        Spacer(Modifier.height(8.dp))
        for (t in ts) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(t.name, fontWeight = FontWeight.Bold)
                    if (t.info.isNotEmpty()) {
                        Text(t.info, color = HxMuted, fontSize = 11.sp)
                    }
                }
                Button(
                    onClick = {
                        if (confirm == t.id) {
                            confirm = -1
                            CaptureService.endTarget(t.id)
                        } else {
                            confirm = t.id
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor =
                            if (confirm == t.id) HxCrimson else Color(0xFF26262F),
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        if (confirm == t.id) "TAP AGAIN" else "END",
                        fontWeight = FontWeight.Bold, fontSize = 12.sp
                    )
                }
            }
        }
    }
}
