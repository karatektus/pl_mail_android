package de.plmail.core.designsystem

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * How a model's words look (#184), the web's #713 look: the assistant's violet into blue, which
 * nothing else in plMail uses, so it means only "a model made this".
 *
 * The values are the web's (`rgb(139 92 246)` → `rgb(59 130 246)`), not theme tokens: the point is
 * that they do not change with the theme, the way the web's stay the same on every one.
 */
object AiLook {
    val violet = Color(0xFF8B5CF6)
    val blue = Color(0xFF3B82F6)

    /** Left to right, for a pressed switch, a sparkle, a watermark. */
    val gradient: Brush
        get() = Brush.horizontalGradient(listOf(violet, blue))

    /** The ✦ the web puts before every AI label. */
    const val SPARKLE = "✦"
}

/**
 * A model's text, on the sheet the web lays over a mail (#713): square corners, a dashed violet
 * edge, a faint violet-to-blue wash mixed into the surface so it is the same on a light and a dark
 * theme, and [tag] ("AI translation") as a faint watermark in the lower right, behind the text,
 * rather than a label repeating what the switch above already says.
 */
@Composable
fun AiSheet(
    tag: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val surface = PlMailTheme.colors.raised
    val top = AiLook.violet.copy(alpha = 0.07f).compositeOver(surface)
    val bottom = AiLook.blue.copy(alpha = 0.04f).compositeOver(surface)
    val edge = AiLook.violet.copy(alpha = 0.5f)

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(top, bottom)))
                .drawBehind {
                    val stroke = 1.dp.toPx()
                    drawRect(
                        color = edge,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size(size.width - stroke, size.height - stroke),
                        style =
                            Stroke(
                                width = stroke,
                                pathEffect =
                                    PathEffect.dashPathEffect(
                                        floatArrayOf(4.dp.toPx(), 3.dp.toPx())
                                    ),
                            ),
                    )
                }
    ) {
        AiWatermark(tag)

        Column(
            modifier =
                Modifier.fillMaxWidth()
                    // Room at the foot for the watermark: behind a paragraph it is a
                    // mark, behind the last line or a button it is in the way.
                    .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 40.dp),
            content = content,
        )
    }
}

@Composable
private fun BoxScope.AiWatermark(tag: String) {
    Text(
        text = "${AiLook.SPARKLE} $tag",
        modifier =
            Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 9.dp).alpha(0.16f),
        style =
            TextStyle(
                brush = AiLook.gradient,
                fontSize = 19.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.01).sp,
            ),
        maxLines = 1,
    )
}

/**
 * Three dots breathing out of phase, between asking a model and its first word: they say "working"
 * and claim nothing about how far along it is, which is as much as anybody knows while a model
 * loads. The web's `.ai-pending`.
 */
@Composable
fun AiPendingDots(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "ai-pending")
    val color = LocalContentColor.current

    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(3) { index ->
            val alpha =
                transition.animateFloat(
                    initialValue = 0.25f,
                    targetValue = 0.25f,
                    animationSpec =
                        infiniteRepeatable(
                            animation =
                                keyframes {
                                    durationMillis = 1_400
                                    0.25f at 0
                                    1f at 560
                                    0.25f at 1_120
                                },
                            repeatMode = RepeatMode.Restart,
                            initialStartOffset =
                                androidx.compose.animation.core.StartOffset(index * 200),
                        ),
                    label = "dot$index",
                )

            Box(modifier = Modifier.size(4.dp).alpha(alpha.value).background(color, CircleShape))
        }
    }
}

/** "✦ Label" in the gradient, for a button that asks a model for something. */
@Composable
fun AiLabel(text: String, modifier: Modifier = Modifier, style: TextStyle = TextStyle.Default) {
    Text(
        text = "${AiLook.SPARKLE} $text",
        modifier = modifier,
        style = style.merge(TextStyle(brush = AiLook.gradient, fontWeight = FontWeight.SemiBold)),
    )
}

/**
 * ✦ in the AI gradient as an icon: sized and centred like a 24dp Material icon, so it lines up with
 * the icons beside it in a bar or a menu.
 */
@Composable
fun AiSparkle(modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(24.dp), contentAlignment = Alignment.Center) {
        Text(
            text = AiLook.SPARKLE,
            style = TextStyle(brush = AiLook.gradient, fontSize = 20.sp, lineHeight = 20.sp),
        )
    }
}
