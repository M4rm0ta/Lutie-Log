package com.example.lutielog.ui.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun HandsetHomePoster(content: HomePosterContent) {
    val recap = content.lastWorkout.takeIf { content.planTitle == null }
    val title = content.planTitle ?: recap?.title ?: if (content.inProgress) "本场训练" else "力量训练"
    val pairLines = title.length == 4 && title.all { it.code in 0x3400..0x9FFF }
    BoxWithConstraints(Modifier.fillMaxWidth().background(Color.Black)) {
        val posterWidth = maxWidth
        val size = if (title.length <= 4) (posterWidth.value * .138f).coerceIn(38f, 57f).sp else 28.sp
        content.artwork?.let {
            Image(painterResource(it), null, Modifier.matchParentSize(), contentScale = ContentScale.Fit)
        }
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to Color.Black.copy(alpha = .65f), .54f to Color.Transparent
        )))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            .65f to Color.Transparent, 1f to Color.Black.copy(alpha = .47f)
        )))
        Column(
            Modifier.fillMaxWidth().heightIn(min = posterWidth * .75f).padding(horizontal = 18.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.Bottom
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Spacer(Modifier.size(16.dp, 3.dp).background(Color(0xFFDAF56A)))
                Text(recap?.let { "上次训练  " + it.date } ?: if (content.inProgress) "训练中" else if (content.planTitle != null) "本次计划" else "训练日志",
                    color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(5.dp))
            Text(
                if (pairLines) title.take(2) + "\n" + title.drop(2) else title,
                modifier = Modifier.widthIn(max = posterWidth * .55f),
                color = Color.White, fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.ExtraBold, fontSize = size, lineHeight = size * 1.04f,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height((posterWidth * .065f).coerceIn(16.dp, 28.dp)))
            Text(recap?.summary ?: content.detail, color = Color.White,
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
internal fun HandsetTrainingButton(label: String, style: HomeButtonStyle, enabled: Boolean, onClick: () -> Unit) {
    val compact = style == HomeButtonStyle.Compact
    Button(
        onClick = onClick, enabled = enabled,
        modifier = if (compact) Modifier.widthIn(min = 148.dp).minimumInteractiveComponentSize()
            else Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = if (compact) RoundedCornerShape(50) else RoundedCornerShape(13.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = if (compact) 9.dp else 12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.headlineMedium, fontSize = if (compact) 15.sp else 17.sp,
            fontWeight = FontWeight.Bold)
        if (compact) Spacer(Modifier.width(12.dp)) else Spacer(Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(if (compact) 17.dp else 21.dp))
    }
}
