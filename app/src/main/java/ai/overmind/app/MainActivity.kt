package ai.overmind.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Ink = Color(0xFF090D18)
private val Panel = Color(0xFF121A2A)
private val Panel2 = Color(0xFF182338)
private val Muted = Color(0xFF8794AD)
private val White = Color(0xFFF4F7FF)
private val Violet = Color(0xFF9B8CFF)
private val Cyan = Color(0xFF55D6D0)
private val Green = Color(0xFF5CDBA5)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { OvermindApp() }
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Rounded.GridView),
    Chat("Chat", Icons.Rounded.ChatBubbleOutline),
    Swarm("Swarm", Icons.Rounded.Hub),
    Terminal("Terminal", Icons.Rounded.Terminal),
    Workspace("Files", Icons.Rounded.FolderOpen)
}

@Composable
private fun OvermindApp() {
    var selected by remember { mutableStateOf(Tab.Home) }
    var prompt by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Ink,
            surface = Panel,
            primary = Violet,
            secondary = Cyan,
            onBackground = White,
            onSurface = White
        )
    ) {
        Scaffold(
            containerColor = Ink,
            bottomBar = {
                NavigationBar(
                    containerColor = Color(0xFF0E1523),
                    contentColor = White,
                    tonalElevation = 0.dp
                ) {
                    Tab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = selected == tab,
                            onClick = { selected = tab },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label, fontSize = 10.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Violet,
                                selectedTextColor = Violet,
                                indicatorColor = Color(0xFF292544),
                                unselectedIconColor = Muted,
                                unselectedTextColor = Muted
                            )
                        )
                    }
                }
            }
        ) { padding ->
            when (selected) {
                Tab.Home -> HomeScreen(
                    padding = padding,
                    prompt = prompt,
                    onPromptChange = { prompt = it },
                    running = running,
                    onRun = { if (prompt.isNotBlank()) running = true }
                )
                Tab.Chat -> SimpleScreen(padding, "Command chat", "Your conversations with the Overmind coordinator.", Icons.Rounded.ChatBubbleOutline)
                Tab.Swarm -> SwarmScreen(padding)
                Tab.Terminal -> SimpleScreen(padding, "Terminal", "A secure command workspace will appear here.", Icons.Rounded.Terminal)
                Tab.Workspace -> SimpleScreen(padding, "Workspace", "Projects, files and agent-generated artifacts.", Icons.Rounded.FolderOpen)
            }
        }
    }
}

@Composable
private fun HomeScreen(
    padding: PaddingValues,
    prompt: String,
    onPromptChange: (String) -> Unit,
    running: Boolean,
    onRun: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(42.dp).clip(RoundedCornerShape(14.dp))
                        .background(Brush.linearGradient(listOf(Violet, Color(0xFF5B7CFA)))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Hub, null, tint = Color.White, modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text("PROJECT", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("OVERMIND", color = White, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp)
                }
                Surface(color = Color(0xFF15352F), shape = CircleShape) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).background(Green, CircleShape))
                        Spacer(Modifier.width(6.dp))
                        Text("SYSTEM ONLINE", color = Green, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Your command center", color = White, fontSize = 27.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp)
                Text("One mission. A coordinated team of agents.", color = Muted, fontSize = 13.sp)
            }
        }
        item {
            Box(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF29264F), Color(0xFF172B43), Color(0xFF12333A))))
                    .border(1.dp, Color(0xFF45416F), RoundedCornerShape(24.dp))
                    .padding(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.AutoAwesome, null, tint = Cyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("NEW MISSION", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                        Spacer(Modifier.weight(1f))
                        Text("⌘ 01", color = Color(0xFFB7B2E8), fontSize = 10.sp)
                    }
                    Text("What should we build today?", color = White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = onPromptChange,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Describe a task for your agents...", color = Muted, fontSize = 13.sp) },
                        minLines = 2,
                        shape = RoundedCornerShape(15.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color(0xFF101A2A),
                            unfocusedContainerColor = Color(0xFF101A2A),
                            focusedBorderColor = Violet,
                            unfocusedBorderColor = Color(0xFF35425A),
                            focusedTextColor = White,
                            unfocusedTextColor = White,
                            cursorColor = Cyan
                        )
                    )
                    Button(
                        onClick = onRun,
                        modifier = Modifier.fillMaxWidth().height(49.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Violet)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (running) "Mission queued (demo)" else "Launch mission", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        Icon(Icons.Rounded.ArrowForward, null)
                    }
                    Text("Agent execution is a UI preview. Connect providers in a later build.", color = Color(0xFF9DA9C1), fontSize = 10.sp)
                }
            }
        }
        item {
            SectionHeader("AGENT SWARM", "View team", Icons.Rounded.Groups)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AgentCard("CORE", "Commander", "Orchestrating", Violet, Icons.Rounded.Psychology, Modifier.weight(1f))
                AgentCard("AGENT 01", "Researcher", "Standby", Cyan, Icons.Rounded.Search, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AgentCard("AGENT 02", "Builder", "Standby", Green, Icons.Rounded.Code, Modifier.weight(1f))
                AgentCard("AGENT 03", "Critic", "Standby", Color(0xFFFFB86B), Icons.Rounded.Rule, Modifier.weight(1f))
            }
        }
        item {
            SectionHeader("LIVE OVERVIEW", "All systems", Icons.Rounded.Insights)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard("ACTIVE TASKS", "00", "No tasks running", Modifier.weight(1f))
                MetricCard("CONNECTED AGENTS", "01/04", "Coordinator ready", Modifier.weight(1f))
                MetricCard("SUCCESS RATE", "—", "Awaiting data", Modifier.weight(1f))
            }
        }
        item {
            SectionHeader("ACTIVITY", "View log", Icons.Rounded.Bolt)
            Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    ActivityRow("Workspace initialized", "Overmind core is ready", "NOW", Green, Icons.Rounded.CheckCircle)
                    HorizontalDivider(color = Color(0xFF263247))
                    ActivityRow("Swarm standing by", "3 specialist agents available", "READY", Cyan, Icons.Rounded.Groups)
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                Text("OVERMIND  •  BUILD 0.1.0  •  LOCAL-FIRST", color = Color(0xFF56647D), fontSize = 9.sp, letterSpacing = 1.sp)
            }
        }
    }
}

@Composable
private fun AgentCard(tag: String, name: String, status: String, accent: Color, icon: ImageVector, modifier: Modifier = Modifier) {
    Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = modifier) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = accent, modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(6.dp).background(if (status == "Orchestrating") Green else Color(0xFF64728A), CircleShape))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tag, color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text(name, color = White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(status, color = accent, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String, note: String, modifier: Modifier = Modifier) {
    Surface(color = Panel, shape = RoundedCornerShape(16.dp), modifier = modifier) {
        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(label, color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, color = White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
            Text(note, color = Muted, fontSize = 8.sp, maxLines = 2)
        }
    }
}

@Composable
private fun SectionHeader(title: String, action: String, icon: ImageVector) {
    Row(Modifier.fillMaxWidth().padding(bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Violet, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(7.dp))
        Text(title, color = White, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
        Spacer(Modifier.weight(1f))
        Text(action, color = Cyan, fontSize = 10.sp)
        Icon(Icons.Rounded.ChevronRight, null, tint = Cyan, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun ActivityRow(title: String, detail: String, time: String, accent: Color, icon: ImageVector) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(accent.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = accent, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = Muted, fontSize = 10.sp)
        }
        Text(time, color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SwarmScreen(padding: PaddingValues) {
    Column(Modifier.fillMaxSize().padding(padding).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Agent swarm", color = White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
        Text("A small team, one shared mission.", color = Muted, fontSize = 13.sp)
        AgentCard("CORE", "Commander", "Orchestrating", Violet, Icons.Rounded.Psychology, Modifier.fillMaxWidth())
        AgentCard("AGENT 01", "Researcher", "Standby", Cyan, Icons.Rounded.Search, Modifier.fillMaxWidth())
        AgentCard("AGENT 02", "Builder", "Standby", Green, Icons.Rounded.Code, Modifier.fillMaxWidth())
        AgentCard("AGENT 03", "Critic", "Standby", Color(0xFFFFB86B), Icons.Rounded.Rule, Modifier.fillMaxWidth())
    }
}

@Composable
private fun SimpleScreen(padding: PaddingValues, title: String, subtitle: String, icon: ImageVector) {
    Column(
        Modifier.fillMaxSize().padding(padding).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(76.dp).clip(RoundedCornerShape(24.dp)).background(Panel2), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Violet, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(20.dp))
        Text(title, color = White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(subtitle, color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(18.dp))
        Surface(color = Color(0xFF292544), shape = CircleShape) {
            Text("COMING IN THE NEXT BUILD", color = Violet, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp))
        }
    }
}
