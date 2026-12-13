package work.notifique_me.nativeapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.weight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import work.notifique_me.nativeapp.auth.AuthScreenState

@Composable
internal fun NativePwaFrame(
    user: AuthScreenState.SignedIn?,
    selectedSection: String,
    onNavigate: (String) -> Unit,
    onLogout: () -> Unit,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val compact = maxWidth < 700.dp
        if (user == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { content() }
        } else if (compact) {
            Column(modifier = Modifier.fillMaxSize()) {
                NativePwaMobileHeader(user = user, onLogout = onLogout)
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) { content() }
            }
        } else {
            Row(modifier = Modifier.fillMaxSize()) {
                NativePwaSidebar(user, selectedSection, onNavigate, onLogout)
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) { content() }
            }
        }
    }
}

@Composable
private fun NativePwaSidebar(
    user: AuthScreenState.SignedIn,
    selectedSection: String,
    onNavigate: (String) -> Unit,
    onLogout: () -> Unit,
) {
    val items = when (user.role) {
        "owner" -> listOf("dashboard" to "Dashboard", "management" to "Área do Dono")
        "reseller" -> listOf("dashboard" to "Dashboard", "management" to "Área da Revenda")
        "admin" -> listOf(
            "dashboard" to "Dashboard", "admin" to "Usuários", "groups" to "Grupos",
            "messages" to "Mensagens", "conversations" to "Conversas", "marketing" to "Central de Marketing",
            "schedules" to "Agendamentos", "history" to "Histórico", "logs" to "Logs",
            "billing" to "Plano & Cobrança", "security" to "Segurança",
        )
        else -> listOf("inbox" to "Minhas notificações")
    }
    Column(
        modifier = Modifier.width(280.dp).fillMaxHeight().background(Color(0xFF0D0D0D)).border(2.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("N", modifier = Modifier.background(MaterialTheme.colorScheme.primary).padding(horizontal = 13.dp, vertical = 9.dp), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Column {
                    Text("NOTIFIQUE-ME", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    Text(roleLabel(user.role), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                roleBadge(user.role),
                modifier = Modifier.padding(top = 12.dp).background(if (user.role == "owner" || user.role == "admin") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 8.dp, vertical = 4.dp),
                color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp,
            )
        }
        Spacer(Modifier.height(2.dp).fillMaxWidth().background(MaterialTheme.colorScheme.outline))
        Column(modifier = Modifier.weight(1f).padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items.forEach { (key, label) ->
                val active = selectedSection == key || (key == "admin" && selectedSection == "groups")
                Row(
                    modifier = Modifier.fillMaxWidth().background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent).clickable { onNavigate(key) }.padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("•", color = if (active) Color.White else MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 10.dp))
                    Text(label, color = if (active) Color.White else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                }
            }
        }
        Column(modifier = Modifier.padding(16.dp)) {
            Text(user.name.ifBlank { "Usuário" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            Text(user.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(user.role.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
            Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp).clickable { onLogout() }.border(2.dp, MaterialTheme.colorScheme.outline).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("↪", color = MaterialTheme.colorScheme.onSurface)
                Text("Sair", modifier = Modifier.padding(start = 10.dp))
            }
        }
    }
}

@Composable
private fun NativePwaMobileHeader(user: AuthScreenState.SignedIn, onLogout: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).border(2.dp, MaterialTheme.colorScheme.outline).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("N", modifier = Modifier.background(MaterialTheme.colorScheme.primary).padding(horizontal = 9.dp, vertical = 5.dp), color = Color.White, fontWeight = FontWeight.Bold)
        Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
            Text("NOTIFIQUE-ME", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(user.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Text("Sair", modifier = Modifier.clickable { onLogout() }.border(2.dp, MaterialTheme.colorScheme.outline).padding(horizontal = 10.dp, vertical = 7.dp), fontWeight = FontWeight.Bold)
    }
}

private fun roleLabel(role: String) = when (role) { "owner" -> "Super Admin Panel"; "reseller" -> "Reseller Panel"; "admin" -> "Admin Panel"; else -> "Área do usuário" }
private fun roleBadge(role: String) = when (role) { "owner" -> "♛ OWNER"; "reseller" -> "✓ REVENDA"; "admin" -> "ADMIN"; else -> "USER" }
