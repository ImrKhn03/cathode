package io.github.imrkhn03.cathode.design

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb

/**
 * The living backdrop behind the TV screens: slow pools of light that take their colour from whatever is
 * in focus. A shader on Android 13 and later, a still gradient before that or when [still] is set.
 */
@Composable
fun Aurora(tint: Color, modifier: Modifier = Modifier, still: Boolean = false, strength: Float = 1f) {
    val shown by animateColorAsState(tint, tween(TINT_MS), label = "backdrop tint")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ShaderAurora(shown, modifier, still, strength)
    } else {
        Box(
            modifier.background(
                Brush.radialGradient(
                    colors = listOf(lerp(CathodeColors.TubeBlack, shown, 0.34f * strength), CathodeColors.TubeBlack),
                    center = Offset(0.2f, 0.1f),
                    radius = 1600f,
                ),
            ),
        )
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun ShaderAurora(tint: Color, modifier: Modifier, still: Boolean, strength: Float) {
    val seconds = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(still) {
        if (still) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { seconds.floatValue = (it - start) / 1_000_000_000f }
        }
    }
    Box(
        modifier.drawWithCache {
            val shader = RuntimeShader(AURORA)
            val brush = ShaderBrush(shader)
            shader.setFloatUniform("size", size.width, size.height)
            shader.setColorUniform("base", CathodeColors.TubeBlack.toArgb())
            shader.setColorUniform("accent", CathodeColors.DeepPhosphor.toArgb())
            onDrawBehind {
                shader.setFloatUniform("time", seconds.floatValue)
                shader.setFloatUniform("strength", strength)
                shader.setColorUniform("tint", tint.toArgb())
                drawRect(brush)
            }
        },
    )
}

private const val TINT_MS = 900

private const val AURORA = """
uniform float2 size;
uniform float time;
uniform float strength;
layout(color) uniform half4 tint;
layout(color) uniform half4 accent;
layout(color) uniform half4 base;

half4 main(float2 p) {
    float2 uv = p / size;
    float aspect = size.x / size.y;
    float2 q = float2(uv.x * aspect, uv.y);
    float t = time * 0.06;
    float2 a = float2((0.22 + 0.10 * sin(t * 1.3)) * aspect, 0.18 + 0.10 * cos(t));
    float2 b = float2((0.82 + 0.08 * cos(t * 0.9)) * aspect, 0.80 + 0.12 * sin(t * 1.1));
    float2 c = float2((0.62 + 0.16 * sin(t * 0.7 + 1.0)) * aspect, 0.06 + 0.08 * cos(t * 1.7));
    float da = distance(q, a);
    float db = distance(q, b);
    float dc = distance(q, c);
    half3 color = base.rgb;
    color += tint.rgb * 0.36 * strength * exp(-da * da * 2.0);
    color += accent.rgb * 0.22 * strength * exp(-db * db * 2.6);
    color += tint.rgb * 0.14 * strength * exp(-dc * dc * 4.0);
    float edge = smoothstep(1.2, 0.3, distance(uv, float2(0.5, 0.45)));
    color *= mix(0.62, 1.0, edge);
    float grain = fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453);
    color += (grain - 0.5) / 255.0;
    return half4(color, 1.0);
}
"""
