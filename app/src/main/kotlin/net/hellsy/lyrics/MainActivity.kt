package net.hellsy.lyrics

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.hellsy.lyrics.learning.LyricsWorker
import net.hellsy.lyrics.overlay.LyricsOverlayService

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Schedule the background learning loop
        LyricsWorker.schedule(this)

        setContent {
            HellsyTheme {
                MainScreen(
                    onToggleOverlay = { enable ->
                        if (enable) {
                            if (!Settings.canDrawOverlays(this)) {
                                startActivity(
                                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:$packageName"))
                                )
                            } else {
                                LyricsOverlayService.start(this)
                            }
                        } else {
                            LyricsOverlayService.stop(this)
                        }
                    },
                    onOpenNotifAccess = {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                )
            }
        }
    }
}

// ─── UI ───────────────────────────────────────────────────────────────────────

@Composable
fun MainScreen(
    onToggleOverlay: (Boolean) -> Unit,
    onOpenNotifAccess: () -> Unit
) {
    var overlayEnabled by remember { mutableStateOf(false) }

    val bg = Color(0xFF0A0A0F)
    val card = Color(0xFF141420)
    val accent = Color(0xFF9B7FFF)
    val muted = Color(0x66FFFFFF)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Brand
            Text(
                text = "hellsy\nlyrics",
                color = Color.White,
                fontSize = 36.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                lineHeight = 40.sp
            )
            Text(
                text = "transparent overlay · offline cache · auto-learning",
                color = muted,
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(8.dp))

            // Overlay toggle card
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = card),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Lyrics Overlay", color = Color.White, fontSize = 15.sp,
                            fontWeight = FontWeight.Medium)
                        Text(
                            if (overlayEnabled) "running" else "off",
                            color = if (overlayEnabled) accent else muted,
                            fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = overlayEnabled,
                        onCheckedChange = {
                            overlayEnabled = it
                            onToggleOverlay(it)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = accent,
                            uncheckedThumbColor = muted,
                            uncheckedTrackColor = Color(0xFF2A2A3A)
                        )
                    )
                }
            }

            // Notification access button
            Button(
                onClick = onOpenNotifAccess,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF1A1A2E),
                    contentColor = accent
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Grant Notification Access", fontSize = 13.sp)
            }

            Text(
                text = "Required for auto now-playing detection.\n" +
                       "Overlay permission requested on first enable.",
                color = muted,
                fontSize = 11.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

// ─── Theme ────────────────────────────────────────────────────────────────────

@Composable
fun HellsyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Color(0xFF0A0A0F),
            surface = Color(0xFF141420),
            primary = Color(0xFF9B7FFF)
        ),
        content = content
    )
}
