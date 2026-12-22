package io.github.imrkhn03.cathode.remote

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import io.github.imrkhn03.cathode.design.CathodeColors

private val scheme = darkColorScheme(
    primary = CathodeColors.Phosphor,
    onPrimary = CathodeColors.TubeBlack,
    primaryContainer = CathodeColors.DeepPhosphor,
    onPrimaryContainer = CathodeColors.Ivory,
    secondary = CathodeColors.Phosphor,
    onSecondary = CathodeColors.TubeBlack,
    secondaryContainer = CathodeColors.GlassRaised,
    onSecondaryContainer = CathodeColors.Ivory,
    background = CathodeColors.TubeBlack,
    onBackground = CathodeColors.Ivory,
    surface = CathodeColors.TubeBlack,
    onSurface = CathodeColors.Ivory,
    surfaceVariant = CathodeColors.Glass,
    onSurfaceVariant = CathodeColors.IvoryDim,
    surfaceContainer = CathodeColors.Glass,
    surfaceContainerHigh = CathodeColors.GlassRaised,
    outline = CathodeColors.IvoryDim,
    outlineVariant = CathodeColors.IvoryFaint,
    error = CathodeColors.Red,
    onError = CathodeColors.TubeBlack,
)

@Composable
fun RemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
