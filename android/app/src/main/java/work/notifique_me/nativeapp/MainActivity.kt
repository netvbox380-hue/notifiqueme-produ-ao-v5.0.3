package work.notifique_me.nativeapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { NotifiqueMeFoundation() }
    }
}

@Composable
private fun NotifiqueMeFoundation() {
    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFF7DD3FC),
        background = Color(0xFF0B1220),
        surface = Color(0xFF0B1220),
    )) {
        Scaffold { insets ->
            Column(
                modifier = Modifier.fillMaxSize()
                    .padding(insets)
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("Notifique-me", style = MaterialTheme.typography.headlineLarge)
                Text("Aplicativo Android nativo", style = MaterialTheme.typography.titleMedium)
                Text("Versão de desenvolvimento. A autenticação, as mensagens e as notificações serão integradas antes da distribuição.")
                Text("A versão web e a instalação no iPhone continuam independentes deste aplicativo.")
            }
        }
    }
}
