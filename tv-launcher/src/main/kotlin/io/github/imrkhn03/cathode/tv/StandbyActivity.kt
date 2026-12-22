package io.github.imrkhn03.cathode.tv

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeMark
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.FocusSurface
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.stick.core.RolePreference
import io.github.imrkhn03.cathode.stick.stick
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What a provisioned stick shows on its own screen while no monitor is plugged in. */
class StandbyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            stick.displays.displays.first { it.external != null }
            finish()
        }
        setContent {
            Column(
                Modifier.fillMaxSize().background(CathodeColors.TubeBlack).padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CathodeMark(Modifier.size(width = 120.dp, height = 96.dp), lit = 0f)
                Spacer(Modifier.height(28.dp))
                Label("Plug this phone into a screen", style = CathodeType.Title, align = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Label(
                    "The TV starts by itself when a screen is connected.",
                    color = CathodeColors.IvoryDim,
                    align = TextAlign.Center,
                )
                Spacer(Modifier.height(36.dp))
                Choice("Use this phone as a remote") { become(RolePreference.REMOTE) }
                Spacer(Modifier.height(12.dp))
                Choice("Show the TV on this screen") { become(RolePreference.TV) }
            }
        }
    }

    private fun become(role: RolePreference) {
        lifecycleScope.launch {
            stick.settings.setRole(role)
            startActivity(Intent(this@StandbyActivity, stick.activities.entry))
            finish()
        }
    }
}

@androidx.compose.runtime.Composable
private fun Choice(text: String, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Label(text, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp), align = TextAlign.Center)
    }
}
