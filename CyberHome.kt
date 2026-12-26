package io.aimobix.vpn.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.aimobix.vpn.R

private val Cyan = Color(0xFF00E5FF)
private val Blue = Color(0xFF2979FF)
private val CardBg = Color(0xFF172238)
private val Muted = Color(0xFF9FB0C6)

@Composable
internal fun ShieldMark(modifier: Modifier) {
    Image(painterResource(R.drawable.merajx_shield), contentDescription = "MERAJX", modifier = modifier)
}

@Composable
internal fun CyberConnect(
    phase: String,
    onClick: () -> Unit,
) {
    val spin = rememberInfiniteTransition(label = "rings")
    val angle by spin.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(if (phase == "CONNECTING") 1200 else 9000, easing = LinearEasing)),
        label = "angle",
    )
    val accent =
        when (phase) {
            "CONNECTED" -> Color(0xFF2CFFB0)
            "FAILED", "INVALID" -> Color(0xFFFF5A67)
            else -> Cyan
        }
    Box(
        Modifier.size(196.dp).clip(CircleShape).clickable(enabled = phase != "DISCONNECTING", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 4.dp.toPx()
            drawCircle(Brush.radialGradient(listOf(Color(0xFF1B3357), Color(0xFF0B1020))))
            drawCircle(accent.copy(alpha = 0.18f), size.minDimension / 2f - w, style = Stroke(w * 2.5f))
            drawCircle(Brush.sweepGradient(listOf(accent, Blue, accent)), size.minDimension / 2f - w * 4f, style = Stroke(w))
            drawArc(
                accent,
                angle,
                110f,
                false,
                topLeft = center.copy(center.x - size.width / 2f + w, center.y - size.height / 2f + w),
                size =
                    androidx.compose.ui.geometry
                        .Size(size.width - w * 2f, size.height - w * 2f),
                style = Stroke(w, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ShieldMark(Modifier.size(84.dp))
            Text(
                when (phase) {
                    "CONNECTED" -> "DISCONNECT"
                    "CONNECTING", "RECONNECTING", "OFFLINE" -> "CANCEL"
                    "DISCONNECTING" -> "DISCONNECTING…"
                    else -> "TAP TO CONNECT"
                },
                color = accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
internal fun SpeedPills(
    down: String,
    up: String,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (text in listOf("\u2193 $down", "\u2191 $up")) {
            Text(
                text,
                color = Color.White,
                fontSize = 13.sp,
                modifier =
                    Modifier
                        .background(CardBg, RoundedCornerShape(50))
                        .border(1.dp, Cyan.copy(alpha = 0.25f), RoundedCornerShape(50))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
internal fun ServerCard(
    flag: String,
    name: String,
    detail: String,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CardBg)
            .border(1.dp, Cyan.copy(alpha = 0.25f), shape)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(flag, fontSize = 30.sp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = Muted, fontSize = 12.sp)
        }
        Text("\u203A", color = Muted, fontSize = 24.sp)
    }
}
