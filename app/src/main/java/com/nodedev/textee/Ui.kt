package com.nodedev.textee

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

val Night = Color(0xFF02070D)
val Panel = Color(0xFF0B1823)
val Raised = Color(0xFF12283A)
val Ink = Color(0xFFE8FBFF)
val Soft = Color(0xFF8FB3C4)
val Mint = Color(0xFF2BF0D0)
val OnNeon = Color(0xFF00171C)
val Warn = Color(0xFFA3201A)
val Neon = Brush.linearGradient(listOf(Color(0xFF00B8FF), Color(0xFF00F0F0), Color(0xFF2BFFB0)))
private val faces = listOf(0xFF0A5F8A, 0xFF0B6E63, 0xFF2F4AA0, 0xFF7A2F66, 0xFF3D4F63, 0xFF1F6B3F).map { Color(it) }

@Composable
fun TexteeTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Color(0xFF00E5D8), onPrimary = OnNeon, background = Night, onBackground = Ink, surface = Panel, onSurface = Ink,
        surfaceContainer = Raised, surfaceContainerHigh = Raised, onSurfaceVariant = Soft, secondary = Mint, error = Color(0xFFFF8A80)
    )
) { Surface(Modifier.fillMaxSize(), color = Night, contentColor = Ink) { content() } }

@Composable
fun RoundIcon(@DrawableRes icon: Int, label: String, modifier: Modifier = Modifier, size: Dp = 48.dp, bg: Color = Color.Transparent, tint: Color = Ink, onClick: () -> Unit) =
    Box(modifier.size(size).clip(CircleShape).background(bg).clickable(onClickLabel = label, onClick = onClick), Alignment.Center) {
        Icon(painterResource(icon), label, tint = tint, modifier = Modifier.size(24.dp))
    }

@Composable
fun NeonButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(18.dp)).background(Neon).clickable(onClick = onClick).padding(16.dp, 12.dp), Alignment.Center) {
        Text(text, color = OnNeon, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }

@Composable
fun Face(title: String, key: String, photo: String?, size: Dp = 50.dp) {
    val pic = photo?.let { rememberPicture(Uri.parse(it), 160) }
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 2, size / 2, size / 2, 6.dp)).background(faces[Math.floorMod(key.hashCode(), faces.size)]), Alignment.Center) {
        if (pic != null) Image(pic, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(title.firstOrNull { it.isLetter() }?.uppercase() ?: "#", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}

/** Loads a picture at roughly the size it is shown, so big photos do not fill the memory. */
@Composable
fun rememberPicture(uri: Uri, max: Int): ImageBitmap? {
    val c = LocalContext.current.applicationContext
    return produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            try {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                var s = 1
                while (o.outWidth / (s * 2) >= max || o.outHeight / (s * 2) >= max) s *= 2
                c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }?.asImageBitmap()
            } catch (e: Exception) { null }
        }
    }.value
}

private fun fmt(p: String, t: Long) = SimpleDateFormat(p, Locale.getDefault()).format(Date(t))
fun clock(t: Long) = fmt("h:mm a", t)

private fun daysAgo(t: Long): Int {
    fun mid(x: Long) = Calendar.getInstance().apply { timeInMillis = x; set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
    return Math.round((mid(System.currentTimeMillis()) - mid(t)) / 86_400_000.0).toInt()
}

fun listTime(t: Long): String { val d = daysAgo(t); return when { d <= 0 -> clock(t); d < 7 -> fmt("EEE", t); d < 330 -> fmt("MMM d", t); else -> fmt("MMM yyyy", t) } }
fun dayName(t: Long): String { val d = daysAgo(t); return when { d <= 0 -> "Today"; d == 1 -> "Yesterday"; d < 7 -> fmt("EEEE", t); else -> fmt("MMMM d, yyyy", t) } }
