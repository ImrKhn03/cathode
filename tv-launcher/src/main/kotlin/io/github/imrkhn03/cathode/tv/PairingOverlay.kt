package io.github.imrkhn03.cathode.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.glass
import io.github.imrkhn03.cathode.stick.PairingRequest

@Composable
fun PairingOverlay(request: PairingRequest) {
    Box(Modifier.fillMaxSize().background(CathodeColors.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier.glass(corner = 26.dp, opacity = 0.88f).padding(horizontal = 60.dp, vertical = 42.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Label("PAIR A REMOTE", style = CathodeType.Overline, color = CathodeColors.Phosphor)
            Spacer(Modifier.height(12.dp))
            Label("${request.deviceName} wants to control this TV", style = CathodeType.Title)
            Spacer(Modifier.height(28.dp))
            Label(request.code, style = CathodeType.Code, color = CathodeColors.Phosphor)
            Spacer(Modifier.height(28.dp))
            Label("Type this code on the phone. Ignore it if this was not you.", color = CathodeColors.IvoryDim)
        }
    }
}
