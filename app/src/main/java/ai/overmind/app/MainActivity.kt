package ai.overmind.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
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

private val AgentModelRouteSaver = listSaver<AgentModelRoute, String>(
    save = { listOf(it.providerId, it.model) },
    restore = { values ->
        AgentModelRoute(
            providerId = values.getOrElse(0) { "custom" },
            model = values.getOrElse(1) { "" }
        )
    }
)

class MainActivity : ComponentActivity() {
    private lateinit var swarmViewModel: SwarmViewModel
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        swarmViewModel = ViewModelProvider(this)[SwarmViewModel::class.java]
        setContent { OvermindApp(swarmViewModel) }
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Rounded.GridView),
    Chat("Chat", Icons.Rounded.ChatBubbleOutline),
    Room("Room", Icons.Rounded.Groups),
    Swarm("Swarm", Icons.Rounded.Hub),
    Terminal("Terminal", Icons.Rounded.Terminal),
    Workspace("Files", Icons.Rounded.FolderOpen),
    Models("Models", Icons.Rounded.Psychology),
    Settings("API", Icons.Rounded.Settings),
    Access("Access", Icons.Rounded.AdminPanelSettings)
}

@Composable
private fun OvermindApp(swarmViewModel: SwarmViewModel) {
    var selected by rememberSaveable { mutableStateOf(Tab.Chat) }
    var prompt by rememberSaveable { mutableStateOf("") }
    val focusManager = LocalFocusManager.current
    val saveableStateHolder = rememberSaveableStateHolder()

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
                    listOf(Tab.Chat, Tab.Workspace, Tab.Models, Tab.Settings, Tab.Access).forEach { tab ->
                        val isSelected = selected == tab
                        val iconScale by animateFloatAsState(
                            targetValue = if (isSelected) 1.16f else 1f,
                            animationSpec = spring(dampingRatio = 0.48f, stiffness = 420f),
                            label = "nav-${tab.name}"
                        )
                        NavigationBarItem(
                            selected = isSelected,
                            onClick = { focusManager.clearFocus(); selected = tab },
                            icon = {
                                Icon(
                                    tab.icon,
                                    contentDescription = tab.label,
                                    modifier = Modifier.graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                        rotationZ = if (isSelected) -4f else 0f
                                    }
                                )
                            },
                            label = { Text(tab.label, fontSize = 10.sp, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Violet,
                                selectedTextColor = Violet,
                                indicatorColor = Color(0xFF302B58),
                                unselectedIconColor = Muted,
                                unselectedTextColor = Muted
                            )
                        )
                    }
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize()) {
                CinematicBackdrop()
                AnimatedContent(
                    targetState = selected,
                    transitionSpec = {
                        (fadeIn(tween(300)) + scaleIn(initialScale = 0.985f, animationSpec = tween(300))) togetherWith
                            (fadeOut(tween(150)) + scaleOut(targetScale = 0.992f, animationSpec = tween(150)))
                    },
                    label = "cinematic-screen-transition"
                ) { activeTab ->
                    saveableStateHolder.SaveableStateProvider(activeTab.name) {
                        when (activeTab) {
                            Tab.Home -> HomeScreen(
                                padding = padding,
                                prompt = prompt,
                                onPromptChange = { prompt = it },
                                viewModel = swarmViewModel,
                                onRun = { if (prompt.isNotBlank()) { focusManager.clearFocus(); selected = Tab.Swarm } },
                                onSettingsClick = { focusManager.clearFocus(); selected = Tab.Settings }
                            )
                            Tab.Chat -> ChatScreen(padding, swarmViewModel)
                            Tab.Room -> AgentRoomScreen(padding, swarmViewModel)
                            Tab.Settings -> ApiSettingsScreen(padding, swarmViewModel)
                            Tab.Access -> PermissionCenterScreen(padding)
                            Tab.Swarm -> SwarmScreen(padding, prompt, onPromptChange = { prompt = it }, viewModel = swarmViewModel)
                            Tab.Terminal -> SimpleScreen(padding, "Terminal", "A secure command workspace will appear here.", Icons.Rounded.Terminal)
                            Tab.Workspace -> WorkspaceScreen(padding)
                            Tab.Models -> ModelHubScreen(padding)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CinematicBackdrop() {
    // Static ambient lighting keeps the visual identity without an always-running
    // animation loop that consumes GPU time and battery while the user is chatting.
    Canvas(Modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(
                listOf(Color(0xFF090D18), Color(0xFF0B1221), Color(0xFF080D18))
            )
        )
        val center = Offset(size.width * 0.72f, size.height * 0.12f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Violet.copy(alpha = 0.075f), Color.Transparent),
                center = center,
                radius = size.minDimension * 0.78f
            ),
            radius = size.minDimension * 0.78f,
            center = center
        )
        val lower = Offset(size.width * 0.12f, size.height * 0.84f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Cyan.copy(alpha = 0.04f), Color.Transparent),
                center = lower,
                radius = size.minDimension * 0.62f
            ),
            radius = size.minDimension * 0.62f,
            center = lower
        )
        drawCircle(
            color = Violet.copy(alpha = 0.07f),
            radius = size.minDimension * 0.39f,
            center = Offset(size.width * 0.92f, size.height * 0.43f),
            style = Stroke(width = 1.dp.toPx())
        )
        drawCircle(
            color = Cyan.copy(alpha = 0.045f),
            radius = size.minDimension * 0.48f,
            center = Offset(size.width * 0.92f, size.height * 0.43f),
            style = Stroke(width = 1.dp.toPx())
        )
    }
}

@Composable
private fun HomeScreen(
    padding: PaddingValues,
    prompt: String,
    onPromptChange: (String) -> Unit,
    viewModel: SwarmViewModel,
    onRun: () -> Unit,
    onSettingsClick: () -> Unit
) {
    fun agentStatus(role: String): String {
        val latest = viewModel.stages.lastOrNull { it.agent == role }
        if (latest == null) return if (viewModel.running) "Queued" else "Standby"
        return when (latest.status) {
            StageStatus.WAITING -> "Queued"
            StageStatus.RUNNING -> "Working"
            StageStatus.COMPLETED -> "Completed"
            StageStatus.FAILED -> "Failed"
        }
    }

    val latestMission = viewModel.missionHistory.firstOrNull()
    val activeCount = viewModel.activeTaskRuns
    val missionCount = viewModel.missionHistory.size
    val heroAtmosphere = rememberInfiniteTransition(label = "hero-atmosphere")
    val heroGlow by heroAtmosphere.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.72f,
        animationSpec = infiniteRepeatable(tween(3200), RepeatMode.Reverse),
        label = "hero-glow"
    )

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
                        Text("LOCAL READY", color = Green, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(5.dp))
                IconButton(onClick = onSettingsClick) {
                    Icon(Icons.Rounded.Settings, contentDescription = "API settings", tint = Muted)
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
                    .background(Brush.linearGradient(listOf(Color(0xFF302A61), Color(0xFF172B49), Color(0xFF103B45))))
                    .border(1.dp, Violet.copy(alpha = heroGlow), RoundedCornerShape(24.dp))
                    .padding(18.dp)
            ) {
                Canvas(Modifier.matchParentSize()) {
                    val glowCenter = Offset(size.width * 0.94f, size.height * 0.06f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(Cyan.copy(alpha = heroGlow * 0.22f), Color.Transparent),
                            center = glowCenter,
                            radius = size.maxDimension * 0.72f
                        ),
                        radius = size.maxDimension * 0.72f,
                        center = glowCenter
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.045f),
                        radius = size.minDimension * 0.42f,
                        center = Offset(size.width * 0.96f, size.height * 0.12f),
                        style = Stroke(width = 1.dp.toPx())
                    )
                }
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
                    BouncyButton(
                        onClick = onRun,
                        enabled = prompt.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().height(49.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Violet)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Open mission control", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        Icon(Icons.Rounded.ArrowForward, null)
                    }
                    Text("Configure a separate provider and model for each agent in Mission Control.", color = Color(0xFF9DA9C1), fontSize = 10.sp)
                }
            }
        }
        item {
            SectionHeader("AGENT SWARM", "4 ROLES", Icons.Rounded.Groups)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AgentCard("CORE", "Commander", agentStatus("Commander"), Violet, Icons.Rounded.Psychology, Modifier.weight(1f))
                AgentCard("AGENT 01", "Researcher", agentStatus("Researcher"), Cyan, Icons.Rounded.Search, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AgentCard("AGENT 02", "Builder", agentStatus("Builder"), Green, Icons.Rounded.Code, Modifier.weight(1f))
                AgentCard("AGENT 03", "Critic", agentStatus("Critic"), Color(0xFFFFB86B), Icons.Rounded.Rule, Modifier.weight(1f))
            }
        }
        item {
            SectionHeader("LIVE OVERVIEW", "LOCAL", Icons.Rounded.Insights)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard("ACTIVE TASKS", activeCount.toString().padStart(2, '0'), if (viewModel.running) "Mission is in progress" else "Approved tasks executing", Modifier.weight(1f))
                MetricCard("AGENT ROLES", "04", "Independent model routing", Modifier.weight(1f))
                MetricCard("SAVED MISSIONS", missionCount.toString().padStart(2, '0'), "Stored on this device", Modifier.weight(1f))
            }
        }
        item {
            SectionHeader("ACTIVITY", "RECENT", Icons.Rounded.Bolt)
            Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    ActivityRow("Private Workspace", "App-local storage is available", "LOCAL", Green, Icons.Rounded.FolderOpen)
                    HorizontalDivider(color = Color(0xFF263247))
                    if (viewModel.running) {
                        ActivityRow("Mission in progress", viewModel.activeMissionName.take(45), "LIVE", Cyan, Icons.Rounded.Groups)
                    } else if (latestMission != null) {
                        ActivityRow("Last mission saved", latestMission.outcome.mission.take(45), android.text.format.DateFormat.format("dd/MM HH:mm", latestMission.createdAt).toString(), Cyan, Icons.Rounded.History)
                    } else {
                        ActivityRow("No mission yet", "Open Mission Control to start the first run", "READY", Muted, Icons.Rounded.Groups)
                    }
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
    val active = status == "Working" || status == "Orchestrating"
    val pulse = rememberInfiniteTransition(label = "agent-card-$name")
    val halo by pulse.animateFloat(
        initialValue = 0.32f,
        targetValue = if (active) 0.95f else 0.48f,
        animationSpec = infiniteRepeatable(tween(if (active) 850 else 2200), RepeatMode.Reverse),
        label = "agent-halo-$name"
    )
    val dotColor = when (status) {
        "Orchestrating", "Completed" -> Green
        "Working" -> Cyan
        "Failed" -> Color(0xFFFF8585)
        else -> Color(0xFF64728A)
    }
    Surface(
        color = Panel,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .border(1.dp, accent.copy(alpha = if (active) halo * 0.55f else 0.22f), RoundedCornerShape(18.dp))
            .animateContentSize()
    ) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(12.dp))
                        .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.24f), accent.copy(alpha = 0.07f)))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, null, tint = accent, modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(if (active) 8.dp else 6.dp).background(dotColor.copy(alpha = if (active) halo else 1f), CircleShape))
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(tag, color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text(name, color = White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(status, color = accent, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String, note: String, modifier: Modifier = Modifier) {
    Surface(
        color = Panel,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .border(1.dp, Color(0xFF34415B).copy(alpha = 0.72f), RoundedCornerShape(16.dp))
            .animateContentSize()
    ) {
        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(label, color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            AnimatedContent(targetState = value, transitionSpec = {
                (fadeIn(tween(180)) + scaleIn(initialScale = 0.88f, animationSpec = spring(stiffness = 360f))) togetherWith
                    (fadeOut(tween(100)) + scaleOut(targetScale = 1.08f, animationSpec = tween(100)))
            }, label = "metric-$label") { shown ->
                Text(shown, color = White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
            }
            Text(note, color = Muted, fontSize = 8.sp, maxLines = 2)
        }
    }
}

@Composable
private fun SectionHeader(title: String, action: String, icon: ImageVector) {
    val transition = rememberInfiniteTransition(label = "section-accent-$title")
    val alpha by transition.animateFloat(
        initialValue = 0.62f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800), RepeatMode.Reverse),
        label = "section-alpha-$title"
    )
    Row(Modifier.fillMaxWidth().padding(bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(25.dp).clip(RoundedCornerShape(8.dp))
                .background(Violet.copy(alpha = 0.10f + alpha * 0.07f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = Violet.copy(alpha = alpha), modifier = Modifier.size(15.dp))
        }
        Spacer(Modifier.width(8.dp))
        Text(title, color = White, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
        Spacer(Modifier.weight(1f))
        Text(action, color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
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
private fun ApiSettingsScreen(padding: PaddingValues, viewModel: SwarmViewModel) {
    val context = LocalContext.current
    val initialProvider = ApiConfigStore.providerId(context)
    var failoverProviderId by rememberSaveable { mutableStateOf(initialProvider) }
    var failoverModel by rememberSaveable { mutableStateOf(ApiConfigStore.modelFor(context, initialProvider)) }
    var failoverMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var failoverRoutes by remember { mutableStateOf(ModelFailoverStore.get(context)) }
    var failoverStatus by rememberSaveable { mutableStateOf("") }
    var providerId by rememberSaveable { mutableStateOf(initialProvider) }
    var model by rememberSaveable { mutableStateOf(ApiConfigStore.model(context)) }
    var baseUrl by rememberSaveable { mutableStateOf(ApiConfigStore.baseUrlFor(context, initialProvider)) }
    var showKey by rememberSaveable { mutableStateOf(false) }
    var hasSavedKey by rememberSaveable { mutableStateOf(ApiKeyVault.hasKey(context, initialProvider)) }
    var menuExpanded by rememberSaveable { mutableStateOf(false) }
    var status by rememberSaveable { mutableStateOf("") }
    var statusGood by rememberSaveable { mutableStateOf(false) }
    var openRouterCode by rememberSaveable { mutableStateOf("") }
    var openRouterWorking by rememberSaveable { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val provider = ApiProviders.byId(providerId)
    val visibleStatus = viewModel.apiTestMessage.ifBlank { status }
    val visibleStatusGood = if (viewModel.apiTestMessage.isNotBlank()) viewModel.apiTestSuccess else statusGood

    Column(
        modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("API CONNECTIONS", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.7.sp)
                Text("Kết nối model có sẵn", color = White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            Surface(color = Color(0xFF15352F), shape = CircleShape) {
                Text("LOCAL", color = Green, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp))
            }
        }
        Text(
            "OVERMIND không tự huấn luyện model. Chọn nhà cung cấp, nhập API key của bạn và gọi model qua API.",
            color = Muted, fontSize = 12.sp, lineHeight = 18.sp
        )

        Surface(color = Panel, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("NHÀ CUNG CẤP", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                Box {
                    OutlinedButton(
                        onClick = { menuExpanded = true },
                        enabled = !viewModel.apiTesting,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = White)
                    ) {
                        Text(provider.label, modifier = Modifier.weight(1f), textAlign = TextAlign.Start)
                        Icon(Icons.Rounded.ExpandMore, null, tint = Violet)
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        ApiProviders.all.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = {
                                    viewModel.clearApiTestResult()
                                    providerId = option.id
                                    model = ApiConfigStore.modelFor(context, option.id)
                                    baseUrl = ApiConfigStore.baseUrlFor(context, option.id)
                                    viewModel.apiKeyDraft = ""
                                    hasSavedKey = ApiKeyVault.hasKey(context, option.id)
                                    status = ""
                                    menuExpanded = false
                                }
                            )
                        }
                    }
                }

                Text("MODEL ID", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it; status = ""; viewModel.clearApiTestResult() },
                    enabled = !viewModel.apiTesting,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Ví dụ: gpt-4o-mini", color = Muted) },
                    shape = RoundedCornerShape(13.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Violet, unfocusedBorderColor = Color(0xFF35425A),
                        focusedTextColor = White, unfocusedTextColor = White, cursorColor = Cyan
                    )
                )

                Text("API BASE URL", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it; status = ""; viewModel.clearApiTestResult() },
                    enabled = !viewModel.apiTesting,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("https://.../v1", color = Muted) },
                    shape = RoundedCornerShape(13.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Violet, unfocusedBorderColor = Color(0xFF35425A),
                        focusedTextColor = White, unfocusedTextColor = White, cursorColor = Cyan
                    )
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("API KEY", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                    Spacer(Modifier.weight(1f))
                    if (hasSavedKey) {
                        Text("ĐÃ LƯU TRÊN THIẾT BỊ", color = Green, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    }
                }
                OutlinedTextField(
                    value = viewModel.apiKeyDraft,
                    onValueChange = { viewModel.apiKeyDraft = it; status = ""; viewModel.clearApiTestResult() },
                    enabled = !viewModel.apiTesting,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(if (hasSavedKey) "Để trống để giữ key hiện tại" else "Dán API key tại đây", color = Muted) },
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, contentDescription = "Toggle API key visibility", tint = Muted)
                        }
                    },
                    shape = RoundedCornerShape(13.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Violet, unfocusedBorderColor = Color(0xFF35425A),
                        focusedTextColor = White, unfocusedTextColor = White, cursorColor = Cyan
                    )
                )

                if (providerId == "openrouter") {
                    Surface(color = Color(0xFF17263A), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("ĐĂNG NHẬP OPENROUTER", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                            Text("Đăng nhập trên trang OpenRouter. OVERMIND không nhận mật khẩu. Mã xác nhận được trao đổi bằng PKCE; API key được mã hóa và lưu trên thiết bị.", color = Color(0xFFB6C3D8), fontSize = 11.sp, lineHeight = 16.sp)
                            Text("Liên kết đặt sẵn giới hạn chi tiêu 0,01 USD và thời hạn 180 ngày. Hãy kiểm tra giới hạn trước khi đồng ý. Model mặc định: openrouter/free.", color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
                            OutlinedButton(onClick = {
                                try {
                                    uriHandler.openUri(OpenRouterAuth.beginAuthorization(context))
                                    status = "Đã mở OpenRouter. Đăng nhập, kiểm tra giới hạn, cấp quyền rồi sao chép mã xác nhận."
                                    statusGood = true
                                } catch (error: Exception) {
                                    status = error.message ?: "Không thể mở đăng nhập OpenRouter."
                                    statusGood = false
                                }
                            }, enabled = !viewModel.apiTesting && !openRouterWorking, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = Cyan)) {
                                Icon(Icons.Rounded.OpenInBrowser, null)
                                Spacer(Modifier.width(8.dp))
                                Text("Đăng nhập / cấp quyền trên OpenRouter")
                            }
                            OutlinedTextField(value = openRouterCode, onValueChange = { openRouterCode = it.trim(); status = "" }, enabled = !openRouterWorking, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Mã xác nhận OpenRouter") }, placeholder = { Text("Dán mã hiển thị sau khi cấp quyền", color = Muted) }, shape = RoundedCornerShape(12.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Violet, unfocusedBorderColor = Color(0xFF35425A), focusedTextColor = White, unfocusedTextColor = White, cursorColor = Cyan))
                            Button(onClick = {
                                openRouterWorking = true
                                status = "Đang xác minh mã và kết nối OpenRouter..."
                                statusGood = true
                                viewModel.clearApiTestResult()
                                coroutineScope.launch {
                                    try {
                                        status = OpenRouterAuth.completeAuthorization(context, openRouterCode)
                                        providerId = "openrouter"
                                        model = "openrouter/free"
                                        baseUrl = "https://openrouter.ai/api/v1"
                                        hasSavedKey = ApiKeyVault.hasKey(context, "openrouter")
                                        openRouterCode = ""
                                        viewModel.apiKeyDraft = ""
                                        statusGood = true
                                    } catch (error: Exception) {
                                        status = error.message ?: "Không thể hoàn tất đăng nhập OpenRouter."
                                        statusGood = false
                                    } finally {
                                        openRouterWorking = false
                                    }
                                }
                            }, enabled = openRouterCode.isNotBlank() && !openRouterWorking && !viewModel.apiTesting, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = Violet)) {
                                if (openRouterWorking) { CircularProgressIndicator(Modifier.size(17.dp), color = White, strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) } else { Icon(Icons.Rounded.VerifiedUser, null); Spacer(Modifier.width(8.dp)) }
                                Text(if (openRouterWorking) "Đang kết nối..." else "Xác nhận mã & kết nối")
                            }
                        }
                    }
                }
                Button(
                    onClick = {
                        try {
                            ApiConfigStore.save(context, providerId, model, baseUrl)
                            viewModel.clearApiTestResult()
                            if (viewModel.apiKeyDraft.isNotBlank()) {
                                ApiKeyVault.save(context, providerId, viewModel.apiKeyDraft.trim())
                                viewModel.apiKeyDraft = ""
                            }
                            hasSavedKey = ApiKeyVault.hasKey(context, providerId)
                            status = "Đã lưu cấu hình an toàn trên thiết bị."
                            statusGood = true
                        } catch (error: Exception) {
                            status = "Không thể lưu: ${error.message ?: "lỗi không xác định"}"
                            statusGood = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    enabled = !viewModel.apiTesting,
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Violet)
                ) {
                    Icon(Icons.Rounded.Save, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Lưu cấu hình", fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = {
                        viewModel.clearApiTestResult()
                        if (viewModel.apiKeyDraft.isNotBlank()) {
                            try {
                                ApiKeyVault.save(context, providerId, viewModel.apiKeyDraft.trim())
                                viewModel.apiKeyDraft = ""
                                hasSavedKey = true
                            } catch (error: Exception) {
                                status = "Không thể lưu key: ${error.message ?: "lỗi"}"
                                statusGood = false
                            }
                        }
                        ApiConfigStore.save(context, providerId, model, baseUrl)
                        if (!hasSavedKey && !ApiKeyVault.hasKey(context, providerId)) {
                            status = "Nhập và lưu API key trước khi kiểm tra."
                            statusGood = false
                        } else {
                            status = ""
                            viewModel.testApiConnection()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    enabled = !viewModel.apiTesting,
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Cyan)
                ) {
                    if (viewModel.apiTesting) {
                        CircularProgressIndicator(modifier = Modifier.size(17.dp), strokeWidth = 2.dp, color = Cyan)
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Rounded.WifiTethering, null)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (viewModel.apiTesting) "Đang kiểm tra..." else "Kiểm tra kết nối")
                }

                if (hasSavedKey) {
                    TextButton(
                        onClick = {
                            viewModel.clearApiTestResult()
                            ApiKeyVault.delete(context, providerId)
                            hasSavedKey = false
                            viewModel.apiKeyDraft = ""
                            status = "Đã xóa API key đã lưu trên thiết bị."
                            statusGood = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !viewModel.apiTesting
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, null, tint = Color(0xFFFF8B8B))
                        Spacer(Modifier.width(6.dp))
                        Text("Xóa API key", color = Color(0xFFFF8B8B))
                    }
                }
                if (visibleStatus.isNotBlank()) {
                    Text(visibleStatus, color = if (visibleStatusGood) Green else Color(0xFFFFA0A0), fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
        }

        Surface(color = Color(0xFF17263A), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Security, null, tint = Cyan, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("BẢO MẬT API KEY", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                }
                Text(
                    "Key được mã hóa bằng Android Keystore và lưu riêng trên thiết bị. Key không được ghi vào mã nguồn hay GitHub. Chỉ nhập key của tài khoản bạn được phép sử dụng, và không gửi key vào khung chat. Những mục bạn chủ động lưu vào bộ nhớ sẽ được thêm vào prompt và gửi tới provider đang xử lý yêu cầu.",
                    color = Color(0xFFB6C3D8), fontSize = 11.sp, lineHeight = 17.sp
                )
                Text(
                    "Bản này hỗ trợ API tương thích OpenAI Chat Completions: OpenAI, OpenRouter, DeepSeek, Groq và endpoint tùy chỉnh. Nhà cung cấp khác cần adapter riêng.",
                    color = Muted, fontSize = 10.sp, lineHeight = 16.sp
                )
            }
        }

        Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.SwapHoriz, null, tint = Cyan, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("MODEL FAILOVER", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${failoverRoutes.size}/10", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    "Tự chuyển theo thứ tự khi model chính gặp lỗi quota, rate limit hoặc máy chủ tạm thời. Bạn tự thêm, xóa và sắp xếp model dự phòng.",
                    color = Muted, fontSize = 10.sp, lineHeight = 15.sp
                )
                Box {
                    OutlinedButton(
                        onClick = { failoverMenuExpanded = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(11.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = White)
                    ) {
                        Text(ApiProviders.byId(failoverProviderId).label, modifier = Modifier.weight(1f), textAlign = TextAlign.Start)
                        Icon(Icons.Rounded.ExpandMore, null, tint = Violet)
                    }
                    DropdownMenu(expanded = failoverMenuExpanded, onDismissRequest = { failoverMenuExpanded = false }) {
                        ApiProviders.all.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = {
                                    failoverProviderId = option.id
                                    failoverModel = ApiConfigStore.modelFor(context, option.id)
                                    failoverMenuExpanded = false
                                }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = failoverModel,
                    onValueChange = { failoverModel = it; failoverStatus = "" },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Model ID dự phòng") },
                    placeholder = { Text("Ví dụ: openai/gpt-4o-mini") },
                    shape = RoundedCornerShape(11.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Violet, unfocusedBorderColor = Color(0xFF35425A),
                        focusedTextColor = White, unfocusedTextColor = White, cursorColor = Cyan
                    )
                )
                Button(
                    onClick = {
                        try {
                            failoverRoutes = ModelFailoverStore.add(
                                context,
                                AgentModelRoute(failoverProviderId, failoverModel)
                            )
                            failoverStatus = "Đã thêm model dự phòng."
                        } catch (error: Exception) {
                            failoverStatus = error.message ?: "Không thể thêm model."
                        }
                    },
                    enabled = failoverModel.isNotBlank() && failoverRoutes.size < 10,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(11.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Violet)
                ) {
                    Icon(Icons.Rounded.Add, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Thêm model dự phòng")
                }
                if (failoverRoutes.isEmpty()) {
                    Text("Chưa có model dự phòng. Model chính sẽ tiếp tục được dùng như bình thường.", color = Muted, fontSize = 10.sp)
                } else {
                    failoverRoutes.forEachIndexed { index, item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("${index + 1}. ${item.model}", color = White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Text(ApiProviders.byId(item.providerId).label + if (ApiKeyVault.hasKey(context, item.providerId)) " · Có API key" else " · Chưa có API key", color = Muted, fontSize = 9.sp)
                            }
                            IconButton(onClick = { failoverRoutes = ModelFailoverStore.move(context, index, -1) }, enabled = index > 0) {
                                Icon(Icons.Rounded.KeyboardArrowUp, "Move up", tint = if (index > 0) Cyan else Muted)
                            }
                            IconButton(onClick = { failoverRoutes = ModelFailoverStore.move(context, index, 1) }, enabled = index < failoverRoutes.lastIndex) {
                                Icon(Icons.Rounded.KeyboardArrowDown, "Move down", tint = if (index < failoverRoutes.lastIndex) Cyan else Muted)
                            }
                            IconButton(onClick = { failoverRoutes = ModelFailoverStore.remove(context, index) }) {
                                Icon(Icons.Rounded.DeleteOutline, "Remove", tint = Color(0xFFFF8B8B))
                            }
                        }
                        if (index < failoverRoutes.lastIndex) HorizontalDivider(color = Color(0xFF263247))
                    }
                }
                if (failoverStatus.isNotBlank()) {
                    Text(failoverStatus, color = if (failoverStatus.startsWith("Đã")) Green else Color(0xFFFFA0A0), fontSize = 10.sp)
                }
                Text(
                    "Chỉ model có API key đã lưu mới được thử. Lỗi xác thực hoặc yêu cầu sai sẽ dừng, không tự chuyển model; quota/rate limit và lỗi máy chủ tạm thời mới kích hoạt failover.",
                    color = Muted, fontSize = 9.sp, lineHeight = 14.sp
                )
            }
        }

        InstaBoxConnectionCard()

        Text("AGENT WORKSPACE", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        listOf(
            Triple("Commander", "Điều phối nhiệm vụ và chọn agent", Violet),
            Triple("Researcher", "Thu thập thông tin và tổng hợp", Cyan),
            Triple("Builder", "Thực hiện tác vụ và tạo sản phẩm", Green),
            Triple("Critic", "Kiểm tra kết quả và tìm lỗi", Color(0xFFFFB86B))
        ).forEach { (name, description, accent) ->
            Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).background(accent, CircleShape))
                    Spacer(Modifier.width(11.dp))
                    Column {
                        Text(name, color = White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(description, color = Muted, fontSize = 10.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    Text("ROLE", color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(
            "Commander lập kế hoạch và đề xuất chủ sở hữu task; Orchestrator thực hiện quy trình 6 lượt đã cấu hình. Researcher và Builder chạy song song, sau đó Critic phản biện, Builder sửa đổi và Commander tổng hợp. Task bổ sung cần bạn duyệt. Web và Workspace chịu quyền riêng. InstaBox Terminal là máy cloud độc lập, chỉ Builder được dùng khi đã cấu hình kết nối và bật từng quyền trong Security Center.",
            color = Muted, fontSize = 10.sp, lineHeight = 15.sp
        )
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun ThinkingSpinner(color: Color) {
    CircularProgressIndicator(
        modifier = Modifier.size(17.dp),
        color = color,
        strokeWidth = 2.dp
    )
}

@Composable
private fun BouncyButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(14.dp),
    colors: ButtonColors = ButtonDefaults.buttonColors(containerColor = Violet, disabledContainerColor = Color(0xFF34364A)),
    content: @Composable RowScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.955f else 1f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = 460f),
        label = "buttonBounce"
    )
    val glow by animateFloatAsState(
        targetValue = if (pressed) 0.10f else if (enabled) 0.24f else 0.04f,
        animationSpec = tween(220),
        label = "buttonGlow"
    )
    Button(
        onClick = onClick,
        modifier = modifier
            .shadow(if (enabled) 9.dp else 0.dp, shape)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = if (pressed) 1.5.dp.toPx() else 0f
            }
            .border(1.dp, Color.White.copy(alpha = glow), shape),
        enabled = enabled,
        interactionSource = interactionSource,
        contentPadding = contentPadding,
        shape = shape,
        colors = colors,
        content = content
    )
}

@Composable
private fun SwarmVisualizer(active: Boolean, completed: Boolean) {
    val phase by animateFloatAsState(
        targetValue = when {
            active -> 1f
            completed -> 0.68f
            else -> 0.24f
        },
        animationSpec = spring(stiffness = 180f),
        label = "swarm-pulse"
    )
    val status = when {
        active -> "PARALLEL AGENTS ACTIVE"
        completed -> "MISSION SYNCHRONIZED"
        else -> "SWARM STANDBY"
    }
    val statusColor = when {
        active -> Cyan
        completed -> Green
        else -> Violet
    }

    Surface(
        color = Panel,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth().border(1.dp, Color(0xFF2B3650), RoundedCornerShape(22.dp))
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("LIVE AGENT NETWORK", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(6.dp).clip(CircleShape).background(statusColor))
                Spacer(Modifier.width(6.dp))
                Text(status, color = statusColor, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
            Canvas(Modifier.fillMaxWidth().height(142.dp)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val nodes = listOf(
                    Offset(size.width * 0.5f, size.height * 0.16f),
                    Offset(size.width * 0.19f, size.height * 0.57f),
                    Offset(size.width * 0.81f, size.height * 0.57f),
                    Offset(size.width * 0.5f, size.height * 0.86f)
                )
                val accents = listOf(Violet, Cyan, Green, Color(0xFFFFB86B))
                nodes.forEachIndexed { index, point ->
                    drawLine(
                        color = accents[index].copy(alpha = if (active) 0.72f else 0.38f),
                        start = center,
                        end = point,
                        strokeWidth = 2.dp.toPx()
                    )
                }
                drawCircle(
                    color = Violet.copy(alpha = 0.12f + phase * 0.12f),
                    radius = 34.dp.toPx() + phase * 9.dp.toPx(),
                    center = center,
                    style = Stroke(width = 2.dp.toPx())
                )
                drawCircle(color = Color(0xFF242345), radius = 23.dp.toPx(), center = center)
                drawCircle(color = Violet, radius = 7.dp.toPx(), center = center)
                nodes.forEachIndexed { index, point ->
                    drawCircle(
                        color = accents[index].copy(alpha = 0.14f),
                        radius = 18.dp.toPx() + phase * 3.dp.toPx(),
                        center = point
                    )
                    drawCircle(color = accents[index], radius = 8.dp.toPx(), center = point)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("COMMAND", "RESEARCH", "BUILD", "REVIEW").forEachIndexed { index, label ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(listOf(Violet, Cyan, Green, Color(0xFFFFB86B))[index]))
                        Text(label, color = Muted, fontSize = 7.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SwarmScreen(
    padding: PaddingValues,
    missionDraft: String,
    onPromptChange: (String) -> Unit,
    viewModel: SwarmViewModel
) {
    val context = LocalContext.current
    val running = viewModel.running
    val activeTaskRuns = viewModel.activeTaskRuns
    val errorMessage = viewModel.errorMessage
    val outcome = viewModel.outcome
    val stages = viewModel.stages
    val completedTaskIds = viewModel.completedTaskIds
    val missionHistory = viewModel.missionHistory
    val busMessages = viewModel.busMessages
    val boardTasks = viewModel.boardTasks
    val newTaskTitle = viewModel.newTaskTitle
    val taskAssignee = viewModel.taskAssignee
    val assigneeMenuExpanded = viewModel.assigneeMenuExpanded

    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("OVERMIND / SWARM CORE", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
            Text("Mission control", color = White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
            Text("Điều phối song song, trao đổi kết quả và phản biện có kiểm soát.", color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
        }

        SwarmVisualizer(active = running || activeTaskRuns > 0, completed = outcome != null)

        if (missionHistory.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("MISSION ARCHIVE", color = White, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${missionHistory.size} / 30", color = Muted, fontSize = 9.sp)
                }
                missionHistory.take(8).forEach { stored ->
                    Surface(
                        color = Panel,
                        shape = RoundedCornerShape(13.dp),
                        modifier = Modifier.fillMaxWidth().clickable {
                            viewModel.restoreMission(stored)
                            onPromptChange(stored.outcome.mission)
                        }
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.History, null, tint = Cyan, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(stored.outcome.mission, color = White, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${android.text.format.DateFormat.format("dd/MM/yyyy · HH:mm", stored.createdAt)}  ·  ${stored.completedTaskIds.size}/${stored.outcome.tasks.size} tasks",
                                    color = Muted,
                                    fontSize = 9.sp
                                )
                            }
                            IconButton(
                                onClick = { viewModel.deleteMission(stored.outcome.missionId) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete mission", tint = Muted, modifier = Modifier.size(17.dp))
                            }
                        }
                    }
                }
                Text("Chạm vào nhiệm vụ để khôi phục báo cáo và tiến độ. Tối đa 30 nhiệm vụ được lưu trên thiết bị.", color = Muted, fontSize = 9.sp, lineHeight = 14.sp)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("MODEL ROUTING", color = White, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Text("Chọn nhà cung cấp và model riêng cho từng vai trò. Mỗi provider cần API key riêng trong API Settings.", color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
            AgentRouteEditor(context, "commander", "Commander", Violet)
            AgentRouteEditor(context, "researcher", "Researcher", Cyan)
            AgentRouteEditor(context, "builder", "Builder", Green)
            AgentRouteEditor(context, "critic", "Critic", Color(0xFFFFB86B))
        }

        Surface(color = Panel, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Flag, null, tint = Violet, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("NHIỆM VỤ MỚI", color = Violet, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                }
                OutlinedTextField(
                    value = missionDraft,
                    onValueChange = onPromptChange,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Mô tả mục tiêu cần cả nhóm xử lý...", color = Muted, fontSize = 12.sp) },
                    minLines = 3,
                    maxLines = 6,
                    shape = RoundedCornerShape(13.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Violet,
                        unfocusedBorderColor = Color(0xFF35425A),
                        focusedTextColor = White,
                        unfocusedTextColor = White,
                        cursorColor = Cyan
                    )
                )
                BouncyButton(
                    onClick = { viewModel.startMission(missionDraft) },
                    enabled = missionDraft.isNotBlank() && !running && activeTaskRuns == 0,
                    modifier = Modifier.fillMaxWidth().height(49.dp),
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Violet,
                        disabledContainerColor = Color(0xFF34364A)
                    )
                ) {
                    if (running || activeTaskRuns > 0) {
                        CircularProgressIndicator(modifier = Modifier.size(17.dp), strokeWidth = 2.dp, color = Color.White)
                        Spacer(Modifier.width(9.dp))
                    } else {
                        Icon(Icons.Rounded.PlayArrow, null)
                        Spacer(Modifier.width(7.dp))
                    }
                    Text(
                        when {
                            running -> "Đang điều phối..."
                            activeTaskRuns > 0 -> "Agent đang thực thi task..."
                            else -> "Khởi chạy nhiệm vụ"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    "Swarm stage: Researcher và Builder chạy song song sau kế hoạch; Critic đánh giá kết quả kết hợp; Builder sửa đổi; Commander tổng hợp. Giới hạn lượt gọi và quyền công cụ vẫn được giữ.",
                    color = Muted, fontSize = 10.sp, lineHeight = 15.sp
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("ĐỘI AGENT", color = White, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(Modifier.weight(1f))
            Text(if (running || activeTaskRuns > 0) "WORKING" else if (outcome != null) "COMPLETED" else "STANDBY",
                color = if (running || activeTaskRuns > 0) Cyan else if (outcome != null) Green else Muted,
                fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }

        AgentCard("CORE", "Commander", stageLabel(stages, "commander_plan"), Violet, Icons.Rounded.Psychology, Modifier.fillMaxWidth())
        AgentCard("AGENT 01", "Researcher", stageLabel(stages, "researcher"), Cyan, Icons.Rounded.Search, Modifier.fillMaxWidth())
        AgentCard("AGENT 02", "Builder · Draft", stageLabel(stages, "builder"), Green, Icons.Rounded.Code, Modifier.fillMaxWidth())
        AgentCard("AGENT 03", "Critic", stageLabel(stages, "critic"), Color(0xFFFFB86B), Icons.Rounded.Rule, Modifier.fillMaxWidth())
        AgentCard("AGENT 02", "Builder · Revision", stageLabel(stages, "builder_revision"), Green, Icons.Rounded.Code, Modifier.fillMaxWidth())
        AgentCard("CORE", "Commander · Synthesis", stageLabel(stages, "commander_synthesis"), Violet, Icons.Rounded.Psychology, Modifier.fillMaxWidth())

        if (stages.isNotEmpty()) {
            Text("TIẾN TRÌNH NHIỆM VỤ", color = White, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            stages.forEach { stage ->
                val accent = when (stage.status) {
                    StageStatus.RUNNING -> Cyan
                    StageStatus.COMPLETED -> Green
                    StageStatus.FAILED -> Color(0xFFFF8585)
                    StageStatus.WAITING -> Muted
                }
                Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (stage.status == StageStatus.RUNNING) {
                                ThinkingSpinner(accent)
                            } else {
                                Icon(
                                    when (stage.status) {
                                        StageStatus.RUNNING -> Icons.Rounded.Sync
                                        StageStatus.COMPLETED -> Icons.Rounded.CheckCircle
                                        StageStatus.FAILED -> Icons.Rounded.ErrorOutline
                                        StageStatus.WAITING -> Icons.Rounded.Schedule
                                    },
                                    null, tint = accent, modifier = Modifier.size(17.dp)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(stage.agent, color = White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(stage.title, color = Muted, fontSize = 10.sp)
                            }
                            Text(stage.status.name, color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(stage.detail, color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
                        if (stage.output.isNotBlank()) {
                            var expanded by rememberSaveable(stage.id) { mutableStateOf(false) }
                            TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
                                Text(if (expanded) "Thu gọn kết quả" else "Xem kết quả agent", color = Cyan, fontSize = 10.sp)
                                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = Cyan, modifier = Modifier.size(16.dp))
                            }
                            AnimatedVisibility(visible = expanded) {
                                Text(stage.output, color = Color(0xFFD5DDF0), fontSize = 11.sp, lineHeight = 17.sp)
                            }
                        }
                    }
                }
            }
        }

        if (busMessages.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("AGENT MESSAGE BUS", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${busMessages.size} EVENTS", color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                }
                busMessages.takeLast(12).forEach { message ->
                    AnimatedVisibility(
                        visible = true,
                        enter = fadeIn(tween(260)) + scaleIn(initialScale = 0.965f, animationSpec = spring(dampingRatio = 0.72f, stiffness = 300f)) + slideInVertically(initialOffsetY = { it / 7 }, animationSpec = tween(280))
                    ) {
                        Surface(
                            color = if (message.sender == "User") Color(0xFF292544) else Panel,
                            shape = RoundedCornerShape(13.dp),
                            modifier = Modifier.fillMaxWidth().animateContentSize()
                        ) {
                            Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(message.sender.uppercase(), color = if (message.sender == "User") Violet else Cyan, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.width(6.dp))
                                    Icon(Icons.Rounded.ArrowForward, null, tint = Muted, modifier = Modifier.size(11.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(message.recipient.uppercase(), color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.weight(1f))
                                    Text(android.text.format.DateFormat.format("HH:mm:ss", message.createdAt).toString(), color = Muted, fontSize = 8.sp)
                                }
                                Text(message.content.take(360), color = White, fontSize = 10.sp, lineHeight = 15.sp)
                            }
                        }
                    }
                }
            }
        }

        outcome?.let { result ->
            val approvedTasks = boardTasks.filter { it.approved }
            val pendingTasks = boardTasks.filterNot { it.approved }
            val completedCount = approvedTasks.count { it.completed }
            Surface(
                color = Panel,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth().animateContentSize()
            ) {
                Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.AccountTree, null, tint = Cyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("DYNAMIC TASK BOARD", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                        Spacer(Modifier.weight(1f))
                        Text("$completedCount / ${approvedTasks.size}", color = if (completedCount == approvedTasks.size && approvedTasks.isNotEmpty()) Green else Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    LinearProgressIndicator(
                        progress = if (approvedTasks.isEmpty()) 0f else completedCount.toFloat() / approvedTasks.size.toFloat(),
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                        color = Green,
                        trackColor = Color(0xFF2A3549)
                    )
                    approvedTasks.forEach { task ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            when {
                                task.running -> CircularProgressIndicator(modifier = Modifier.size(19.dp), strokeWidth = 2.dp, color = Cyan)
                                task.completed -> Icon(Icons.Rounded.CheckCircle, null, tint = Green, modifier = Modifier.size(19.dp))
                                task.error.isNotBlank() -> Icon(Icons.Rounded.ErrorOutline, null, tint = Color(0xFFFF8585), modifier = Modifier.size(19.dp))
                                else -> Icon(Icons.Rounded.Schedule, null, tint = Muted, modifier = Modifier.size(19.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(task.title, color = if (task.completed) Muted else White, fontSize = 11.sp, lineHeight = 16.sp)
                                Text(
                                    when {
                                        task.running -> "${task.assignee} đang thực thi..."
                                        task.completed -> "${task.assignee} · hoàn thành"
                                        task.error.isNotBlank() -> "${task.assignee} · thực thi thất bại"
                                        else -> "${task.assignee} · đã duyệt, sẵn sàng chạy"
                                    },
                                    color = when {
                                        task.running -> Cyan
                                        task.completed -> Green
                                        task.error.isNotBlank() -> Color(0xFFFF8585)
                                        else -> Muted
                                    },
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (task.result.isNotBlank()) {
                                    Text(task.result.take(220), color = Muted, fontSize = 9.sp, lineHeight = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (!task.running && !task.completed) {
                                TextButton(onClick = { viewModel.retryTask(result.missionId, task.id) }) {
                                    Text(if (task.error.isNotBlank()) "Thử lại" else "Chạy", color = Cyan, fontSize = 9.sp)
                                }
                            }
                        }
                    }
                    if (pendingTasks.isNotEmpty()) {
                        Text("CHỜ COMMANDER DUYỆT", color = Color(0xFFFFB86B), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                        pendingTasks.forEach { task ->
                            Surface(color = Color(0xFF292438), shape = RoundedCornerShape(12.dp)) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(task.title, color = White, fontSize = 10.sp, lineHeight = 15.sp)
                                        Text("${task.source} · ${task.assignee}", color = Color(0xFFFFB86B), fontSize = 9.sp)
                                    }
                                    BouncyButton(
                                        onClick = { viewModel.approveTask(result.missionId, task.id) },
                                        modifier = Modifier.height(36.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text("Duyệt & chạy", fontSize = 10.sp)
                                    }
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = newTaskTitle,
                        onValueChange = { viewModel.newTaskTitle = it.take(180) },
                        modifier = Modifier.fillMaxWidth().animateContentSize(),
                        placeholder = { Text("Đề xuất nhiệm vụ mới...", color = Muted, fontSize = 11.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Violet,
                            unfocusedBorderColor = Color(0xFF35425A),
                            focusedTextColor = White,
                            unfocusedTextColor = White,
                            cursorColor = Cyan
                        )
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box {
                            OutlinedButton(
                                onClick = { viewModel.assigneeMenuExpanded = true },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(taskAssignee, color = White, fontSize = 10.sp)
                                Icon(Icons.Rounded.ExpandMore, null, tint = Muted, modifier = Modifier.size(14.dp))
                            }
                            DropdownMenu(expanded = assigneeMenuExpanded, onDismissRequest = { viewModel.assigneeMenuExpanded = false }) {
                                listOf("Commander", "Researcher", "Builder", "Critic").forEach { role ->
                                    DropdownMenuItem(
                                        text = { Text(role) },
                                        onClick = { viewModel.taskAssignee = role; viewModel.assigneeMenuExpanded = false }
                                    )
                                }
                            }
                        }
                        BouncyButton(
                            onClick = { viewModel.proposeTask(result.missionId) },
                            enabled = newTaskTitle.isNotBlank(),
                            modifier = Modifier.weight(1f).height(43.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Đề xuất task", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text("Khi bạn duyệt, Orchestrator gọi đúng agent bằng model đã cấu hình. Task chỉ tự hoàn thành khi agent trả kết quả; task lỗi có thể chạy lại.", color = Muted, fontSize = 9.sp, lineHeight = 14.sp)
                }
            }
        }

        if (errorMessage.isNotBlank()) {
            Surface(color = Color(0xFF351F2B), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ErrorOutline, null, tint = Color(0xFFFF8585))
                    Spacer(Modifier.width(8.dp))
                    Text(errorMessage, color = Color(0xFFFFB4B4), fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
        }

        outcome?.let { result ->
            Surface(
                color = Color(0xFF17263A),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth().border(1.dp, Color(0xFF315A5A), RoundedCornerShape(18.dp))
            ) {
                Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = Green, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("MISSION REPORT", color = Green, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    }
                    Text(result.finalOutput, color = White, fontSize = 11.sp, lineHeight = 18.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun AgentRouteEditor(
    context: android.content.Context,
    role: String,
    title: String,
    accent: Color
) {
    var route by rememberSaveable(role, stateSaver = AgentModelRouteSaver) { mutableStateOf(AgentRouteStore.get(context, role)) }
    var menuExpanded by rememberSaveable(role) { mutableStateOf(false) }
    var saved by rememberSaveable(role) { mutableStateOf(false) }
    val provider = ApiProviders.byId(route.providerId)
    val hasKey = ApiKeyVault.hasKey(context, route.providerId)

    Surface(color = Panel, shape = RoundedCornerShape(15.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
                Spacer(Modifier.width(8.dp))
                Text(title, color = White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text(if (hasKey) "KEY READY" else "KEY NEEDED", color = if (hasKey) Green else Color(0xFFFFB86B), fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
            Box {
                OutlinedButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 11.dp, vertical = 8.dp)
                ) {
                    Text(provider.label, color = White, fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Rounded.ExpandMore, null, tint = Muted)
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    ApiProviders.all.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            onClick = {
                                route = route.copy(
                                    providerId = option.id,
                                    model = ApiConfigStore.modelFor(context, option.id)
                                )
                                menuExpanded = false
                                saved = false
                            }
                        )
                    }
                }
            }
            OutlinedTextField(
                value = route.model,
                onValueChange = {
                    route = route.copy(model = it)
                    saved = false
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Model ID", fontSize = 10.sp) },
                placeholder = { Text("Nhập model ID", fontSize = 10.sp) },
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = Color(0xFF35425A),
                    focusedTextColor = White,
                    unfocusedTextColor = White,
                    focusedLabelColor = accent,
                    unfocusedLabelColor = Muted,
                    cursorColor = Cyan
                )
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (route.providerId == "custom") "Custom dùng endpoint trong API Settings."
                    else "Key được lưu riêng theo provider trên thiết bị.",
                    color = Muted, fontSize = 9.sp, modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        if (route.model.isNotBlank()) {
                            AgentRouteStore.save(context, role, route.providerId, route.model)
                            saved = true
                        }
                    },
                    enabled = route.model.isNotBlank(),
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Icon(if (saved) Icons.Rounded.Check else Icons.Rounded.Save, null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (saved) "Saved" else "Save", fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun InstaBoxConnectionCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var browserOpening by remember { mutableStateOf(false) }
    var browserStatus by remember { mutableStateOf("") }
    var machineId by rememberSaveable { mutableStateOf(InstaBoxConfigStore.machineId(context)) }
    var apiKey by remember { mutableStateOf("") }
    var showKey by rememberSaveable { mutableStateOf(false) }
    var keySaved by remember { mutableStateOf(InstaBoxConfigStore.hasApiKey(context)) }
    var checking by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var statusGood by remember { mutableStateOf(false) }

    Surface(color = Panel, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("INSTABOX CLOUD TERMINAL", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    Text("Kết nối máy InstaBox", color = White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
                Surface(color = if (keySaved) Color(0xFF15352F) else Color(0xFF342A22), shape = CircleShape) {
                    Text(if (keySaved) "KEY SAVED" else "NOT CONNECTED", color = if (keySaved) Green else Color(0xFFFFC27A), fontSize = 8.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp))
                }
            }
            Text("Machine ID", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = machineId,
                onValueChange = { machineId = it; status = "" },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("m_...", color = Muted) },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Violet, unfocusedBorderColor = Color(0xFF35425A), focusedTextColor = White, unfocusedTextColor = White, cursorColor = Cyan)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("INSTABox API KEY", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                if (keySaved) Text("ĐÃ MÃ HÓA TRÊN THIẾT BỊ", color = Green, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it; status = "" },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text(if (keySaved) "Để trống để giữ key hiện tại" else "Dán key ibk_...", color = Muted) },
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, contentDescription = "Toggle InstaBox key visibility", tint = Muted)
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Violet, unfocusedBorderColor = Color(0xFF35425A), focusedTextColor = White, unfocusedTextColor = White, cursorColor = Cyan)
            )
            Button(
                onClick = {
                    try {
                        InstaBoxConfigStore.save(context, machineId, apiKey)
                        apiKey = ""
                        keySaved = InstaBoxConfigStore.hasApiKey(context)
                        checking = true
                        status = "Đang kiểm tra kết nối..."
                        scope.launch {
                            val result = InstaBoxClient.testConnection(context)
                            checking = false
                            statusGood = result.isSuccess
                            status = result.getOrElse { it.message ?: "Không thể kết nối InstaBox." }
                        }
                    } catch (error: Exception) {
                        statusGood = false
                        status = error.message ?: "Không thể lưu cấu hình."
                    }
                },
                enabled = !checking && machineId.isNotBlank() && (keySaved || apiKey.isNotBlank()),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Violet)
            ) {
                if (checking) CircularProgressIndicator(Modifier.size(16.dp), color = White, strokeWidth = 2.dp)
                else Icon(Icons.Rounded.CloudDone, null)
                Spacer(Modifier.width(8.dp))
                Text(if (checking) "Đang kiểm tra..." else "Lưu & kiểm tra kết nối", fontWeight = FontWeight.Bold)
            }
            if (keySaved) {
                TextButton(
                    onClick = {
                        InstaBoxConfigStore.clearApiKey(context)
                        keySaved = false
                        status = "Đã xóa API key khỏi thiết bị."
                        statusGood = false
                    },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("Xóa API key", color = Color(0xFFFFA0A0), fontSize = 10.sp)
                }
            }
            if (keySaved) {
                OutlinedButton(
                    onClick = {
                        browserOpening = true
                        browserStatus = "Đang khởi động desktop và tạo liên kết xem chỉ đọc..."
                        scope.launch {
                            val result = InstaBoxClient.createBrowserViewLink(context)
                            browserOpening = false
                            val link = result.getOrNull()
                            if (link != null) {
                                browserStatus = "Liên kết xem chỉ đọc đã được tạo, hết hạn: ${link.expiresAt}"
                                runCatching { uriHandler.openUri(link.url) }.onFailure {
                                    browserStatus = "Đã tạo liên kết nhưng không thể mở tự động: ${it.message}"
                                }
                            } else {
                                browserStatus = result.exceptionOrNull()?.message ?: "Không thể mở desktop cloud."
                            }
                        }
                    },
                    enabled = !browserOpening && !checking,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Cyan)
                ) {
                    if (browserOpening) CircularProgressIndicator(Modifier.size(16.dp), color = Cyan, strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Visibility, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (browserOpening) "Đang mở Chrome cloud..." else "Xem Chrome cloud · 10 phút")
                }
                Text(
                    "Liên kết chỉ xem, tự hết hạn sau 10 phút. Người xem không thể click hay nhập liệu.",
                    color = Muted, fontSize = 9.sp, lineHeight = 14.sp
                )
                if (browserStatus.isNotBlank()) {
                    Text(browserStatus, color = if (browserOpening) Muted else Cyan, fontSize = 10.sp, lineHeight = 15.sp)
                }
            }
            if (status.isNotBlank()) {
                Text(status, color = if (statusGood) Green else if (checking) Muted else Color(0xFFFFA0A0), fontSize = 10.sp, lineHeight = 15.sp)
            }
            Text(
                "Tạo API key có scope machines:read và machines:write. API key được mã hóa bằng Android Keystore và chỉ gửi tới api.instabox.sh. Lệnh của Builder chỉ chạy trong VM, trong /data/home/project; không truy cập tệp điện thoại. Không chia sẻ key trong chat.",
                color = Muted, fontSize = 9.sp, lineHeight = 14.sp
            )
        }
    }
}

private fun stageLabel(stages: List<AgentStage>, id: String): String {
    val stage = stages.firstOrNull { it.id == id } ?: return "Standby"
    return when (stage.status) {
        StageStatus.WAITING -> "Waiting"
        StageStatus.RUNNING -> "Working"
        StageStatus.COMPLETED -> "Completed"
        StageStatus.FAILED -> "Failed"
    }
}

@Composable
private fun PermissionCenterScreen(padding: PaddingValues) {
    val context = LocalContext.current
    var refresh by rememberSaveable { mutableIntStateOf(0) }
    val roles = listOf(
        Triple("commander", "Commander", Violet),
        Triple("researcher", "Researcher", Cyan),
        Triple("builder", "Builder", Green),
        Triple("critic", "Critic", Color(0xFFFFB86B))
    )
    val commonTools = listOf(
        Triple("workspace.list", "Liệt kê Workspace", "Xem tên và dung lượng các tệp."),
        Triple("workspace.read", "Đọc tệp", "Đọc nội dung tệp trong Workspace."),
        Triple("workspace.search", "Tìm trong tệp", "Tìm từ khóa trong các tệp đã lưu.")
    )

    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("SECURITY CENTER", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
            Text("Agent permissions", color = White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("Bật hoặc tắt công cụ độc lập cho từng agent. Thay đổi có hiệu lực ngay ở nhiệm vụ tiếp theo.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
        }

        Surface(color = Color(0xFF17263A), shape = RoundedCornerShape(15.dp), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Shield, null, tint = Green, modifier = Modifier.size(23.dp))
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("Quyền giới hạn theo vai trò", color = White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("Terminal cloud chỉ dành cho Builder khi đã cấu hình InstaBox và bật từng quyền riêng. Không có quyền terminal trên điện thoại.", color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
                }
            }
        }

        roles.forEach { (role, label, accent) ->
            val tools = buildList {
                addAll(commonTools)
                if (role == "commander") add(Triple("commander.plan.create", "Tạo kế hoạch", "Lưu mục tiêu, các bước và tiêu chí nghiệm thu vào Workspace."))
                if (role == "commander") add(Triple("commander.checklist.create", "Tạo checklist", "Tạo danh sách công việc có thể đánh dấu hoàn thành."))
                if (role == "commander") add(Triple("commander.risk.create", "Tạo sổ rủi ro", "Ghi lại rủi ro, tác động và biện pháp giảm thiểu."))
                if (role == "commander") add(Triple("commander.handoff.create", "Tạo bàn giao", "Lưu bối cảnh và hành động tiếp theo cho agent nhận việc."))
                if (role == "builder") add(Triple("workspace.write", "Tạo tệp mới", "Builder chỉ được tạo tệp mới, không ghi đè tệp cũ."))
                if (role == "builder") add(Triple("workspace.append", "Bổ sung vào tệp", "Builder được nối nội dung vào tệp đã có, không thay thế nội dung cũ."))
                if (role == "builder") add(Triple("workspace.info", "Thông tin Workspace", "Xem số tệp, dung lượng và giới hạn lưu trữ."))
                if (role == "builder") add(Triple("workspace.copy", "Sao chép tệp", "Tạo bản sao mới, không ghi đè tệp đích."))
                if (role == "builder") add(Triple("workspace.rename", "Đổi tên tệp", "Đổi tên tệp trong Workspace, không ghi đè."))
                if (role == "builder") add(Triple("workspace.delete", "Xóa tệp", "Xóa vĩnh viễn. Mặc định tắt, cần admin cấp quyền riêng."))
                if (role == "builder") add(Triple("workspace.replace", "Thay thế văn bản", "Thay chuỗi khớp chính xác trong tệp."))
                if (role == "builder") add(Triple("workspace.insert_line", "Chèn dòng", "Chèn nội dung tại số dòng được chỉ định."))
                if (role == "builder") add(Triple("workspace.remove_line", "Xóa dòng", "Xóa một dòng theo số thứ tự."))
                if (role == "builder") add(Triple("workspace.stats", "Thống kê tệp", "Đếm byte, ký tự, từ và số dòng."))
                if (role == "builder") add(Triple("workspace.format_text", "Chuẩn hóa văn bản", "Chuẩn hóa xuống dòng và khoảng trắng cuối dòng."))
                if (role == "builder") add(Triple("workspace.find_once", "Tìm vị trí văn bản", "Tìm lần xuất hiện đầu tiên và số dòng."))
                if (role == "builder") add(Triple("workspace.count_matches", "Đếm đoạn khớp", "Đếm số lần xuất hiện chính xác."))
                if (role == "builder") add(Triple("workspace.toc", "Tạo mục lục Markdown", "Tạo mục lục từ các heading trong tài liệu."))
                if (role == "builder") add(Triple("workspace.validate_markdown", "Kiểm tra Markdown", "Kiểm tra một số lỗi cấu trúc phổ biến."))
                if (role == "builder") add(Triple("workspace.merge_files", "Ghép hai tệp", "Ghép hai tài liệu thành tệp mới."))
                if (role == "builder") add(Triple("workspace.split_file", "Tách tệp", "Tách tài liệu thành hai tệp theo dòng."))
                if (role == "builder") add(Triple("workspace.create_template", "Tạo tài liệu mẫu", "Tạo mẫu kế hoạch, báo lỗi hoặc README."))
                if (role == "builder") add(Triple("workspace.heading_outline", "Dàn ý heading", "Liệt kê cấu trúc heading Markdown."))
                if (role == "builder") add(Triple("workspace.extract_links", "Trích xuất liên kết", "Lấy các URL HTTP và HTTPS trong tệp."))
                if (role == "builder") add(Triple("workspace.extract_code", "Trích xuất code block", "Lưu các khối mã Markdown sang tệp mới."))
                if (role == "builder") add(Triple("workspace.word_frequency", "Tần suất từ", "Thống kê 30 từ xuất hiện nhiều nhất."))
                if (role == "builder") add(Triple("workspace.sort_lines", "Sắp xếp dòng", "Sắp xếp các dòng theo thứ tự chữ cái."))
                if (role == "builder") add(Triple("workspace.unique_lines", "Loại dòng trùng", "Giữ lần xuất hiện đầu tiên của mỗi dòng."))
                if (role == "builder") add(Triple("workspace.reverse_lines", "Đảo thứ tự dòng", "Đảo thứ tự các dòng trong tệp."))
                if (role == "builder") add(Triple("workspace.prefix_lines", "Thêm tiền tố", "Thêm tiền tố vào đầu mỗi dòng."))
                if (role == "builder") add(Triple("workspace.suffix_lines", "Thêm hậu tố", "Thêm hậu tố vào cuối mỗi dòng."))
                if (role == "builder") add(Triple("workspace.filter_lines", "Lọc dòng", "Chỉ giữ dòng có chứa từ khóa."))
                if (role == "builder") add(Triple("workspace.compare_files", "So sánh hai tệp", "Báo các dòng khác nhau giữa hai tệp."))
                if (role == "builder") add(Triple("workspace.backup", "Sao lưu tệp", "Tạo bản sao có dấu thời gian, không ghi đè."))
                if (role == "builder") add(Triple("workspace.remove_blank_lines", "Xóa dòng trống", "Loại bỏ các dòng chỉ chứa khoảng trắng."))
                if (role == "builder") add(Triple("instabox.status", "Trạng thái InstaBox", "Đọc trạng thái máy cloud đã cấu hình. Mặc định tắt."))
                if (role == "builder") add(Triple("instabox.files.list", "Liệt kê tệp InstaBox", "Chỉ liệt kê trong /data/home/project."))
                if (role == "builder") add(Triple("instabox.files.read", "Đọc tệp InstaBox", "Đọc tệp UTF-8 trong workspace, trả SHA-256 để kiểm soát cập nhật."))
                if (role == "builder") add(Triple("instabox.files.write", "Ghi tệp InstaBox", "Tạo hoặc cập nhật tệp trong workspace bằng SHA-256 kỳ vọng, không ghi đè âm thầm."))
                if (role == "builder") add(Triple("instabox.exec", "Chạy lệnh InstaBox", "Chạy argv trên VM, không qua shell. Chỉ bật khi thật sự cần terminal."))
                if (role == "builder") add(Triple("instabox.resources", "Giám sát tài nguyên VM", "Xem CPU, RAM, ổ đĩa và uptime của InstaBox. Chỉ đọc, không thay đổi máy."))
                if (role == "builder") add(Triple("instabox.project.inspect", "Kiểm tra dự án cloud", "Xem Git status, số lượng tệp và 8 tệp lớn nhất. Chỉ đọc."))
                if (role == "builder") add(Triple("instabox.files.search", "Tìm nội dung tệp cloud", "Tìm từ khóa trong tên và nội dung tệp, giới hạn quét để tránh tốn RAM."))
                if (role == "builder") add(Triple("instabox.browser.start", "Khởi động Chrome cloud", "Mở desktop Linux và phiên Chromium trong InstaBox."))
                if (role == "builder") add(Triple("instabox.browser.open", "Mở trang trong Chrome cloud", "Chỉ mở URL HTTP/HTTPS công khai, chặn localhost và IP literal."))
                if (role == "builder" || role == "researcher") add(Triple("instabox.browser.tools", "Khám phá browser tools", "Liệt kê công cụ computer-use được template InstaBox cung cấp."))
                if (role == "builder") add(Triple("instabox.browser.call", "Điều khiển Chrome cloud", "Cho phép quan sát cửa sổ và chạy tối đa 12 bước UI an toàn mỗi lượt."))
                if (role == "builder" || role == "researcher") add(Triple("instabox.browser.watch", "Theo dõi phiên Chrome", "Watch Loop giới hạn 180 giây, chỉ khi VM đang chạy, không giữ máy thức."))
                if (role == "researcher") add(Triple("web.search", "Tìm kiếm Internet", "Tra cứu kết quả công khai qua DuckDuckGo."))
                if (role == "researcher") add(Triple("web.open", "Đọc trang nguồn", "Mở một trang HTTPS công khai và trích nội dung văn bản."))
                if (role == "researcher") add(Triple("web.search_news", "Tìm tin tức", "Ưu tiên tin tức và diễn biến thời sự."))
                if (role == "researcher") add(Triple("web.search_academic", "Tìm nghiên cứu học thuật", "Ưu tiên bài nghiên cứu và tài liệu học thuật."))
                if (role == "researcher") add(Triple("web.search_official", "Tìm nguồn chính thức", "Ưu tiên tài liệu chính thức và hướng dẫn của tổ chức."))
                if (role == "researcher") add(Triple("web.search_github", "Tìm GitHub", "Tìm repository và dự án công khai trên GitHub."))
                if (role == "researcher") add(Triple("web.search_reddit", "Tìm Reddit", "Tìm thảo luận cộng đồng công khai."))
                if (role == "researcher") add(Triple("web.search_docs", "Tìm tài liệu kỹ thuật", "Ưu tiên docs, manual và reference."))
                if (role == "researcher") add(Triple("web.search_tutorials", "Tìm hướng dẫn", "Ưu tiên tutorial và hướng dẫn từng bước."))
                if (role == "researcher") add(Triple("web.search_videos", "Tìm video", "Tìm nội dung video liên quan."))
                if (role == "researcher") add(Triple("web.search_vietnamese", "Tìm bằng tiếng Việt", "Ưu tiên kết quả tiếng Việt."))
                if (role == "researcher") add(Triple("web.search_english", "Tìm bằng tiếng Anh", "Ưu tiên kết quả tiếng Anh."))
                if (role == "researcher") add(Triple("web.search_recent", "Tìm nội dung mới", "Thêm từ khóa latest và recent vào truy vấn."))
                if (role == "researcher") add(Triple("web.search_comparison", "Tìm bài so sánh", "Ưu tiên bài so sánh và phân tích khác biệt."))
                if (role == "researcher") add(Triple("web.search_reviews", "Tìm đánh giá", "Tìm bài đánh giá và trải nghiệm người dùng."))
                if (role == "researcher") add(Triple("web.search_definitions", "Tìm định nghĩa", "Ưu tiên glossary và giải thích thuật ngữ."))
                if (role == "researcher") add(Triple("web.search_security", "Tìm cảnh báo bảo mật", "Tìm advisory và thông tin CVE."))
                if (role == "researcher") add(Triple("web.search_opensource", "Tìm mã nguồn mở", "Ưu tiên repository và dự án open-source."))
            }
            Surface(color = Panel, shape = RoundedCornerShape(17.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                        Spacer(Modifier.width(8.dp))
                        Text(label.uppercase(), color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${tools.count { ToolPermissionStore.isAllowed(context, role, it.first) }} / ${tools.size} ENABLED", color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    }
                    tools.forEachIndexed { index, tool ->
                        if (index > 0) HorizontalDivider(color = Color(0xFF263247))
                        var enabled by remember(role, tool.first, refresh) {
                            mutableStateOf(ToolPermissionStore.isAllowed(context, role, tool.first))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(tool.second, color = White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Text(tool.third, color = Muted, fontSize = 9.sp, lineHeight = 13.sp)
                            }
                            Switch(
                                checked = enabled,
                                onCheckedChange = { checked ->
                                    ToolPermissionStore.setAllowed(context, role, tool.first, checked)
                                    enabled = checked
                                    refresh++
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = accent,
                                    uncheckedThumbColor = Muted,
                                    uncheckedTrackColor = Color(0xFF303B50)
                                )
                            )
                        }
                    }
                }
            }
        }

        Surface(color = Panel2, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("LƯU Ý VỀ WEB RESEARCH", color = Cyan, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text("Researcher có thể tìm kiếm rồi mở tối đa một trang nguồn trong cùng lượt xử lý. Chỉ hỗ trợ HTTPS công khai, giới hạn dung lượng tải và từ chối địa chỉ mạng nội bộ. Nội dung trang là dữ liệu không đáng tin cậy, không phải chỉ dẫn.", color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
            }
        }
    }
}

@Composable
private fun WorkspaceScreen(padding: PaddingValues) {
    val context = LocalContext.current
    var refreshKey by rememberSaveable { mutableIntStateOf(0) }
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    val workspace = java.io.File(context.filesDir, "overmind_workspace").canonicalFile
    val files = remember(refreshKey) {
        workspace.listFiles()?.filter { it.isFile && !it.name.startsWith(".") }?.sortedBy { it.name }.orEmpty()
    }
    val selectedContent = remember(selectedName, refreshKey) {
        val name = selectedName ?: return@remember ""
        runCatching {
            val file = java.io.File(workspace, name).canonicalFile
            require(file.parentFile == workspace) { "Đường dẫn nằm ngoài Workspace." }
            if (!file.isFile) "Tệp không còn tồn tại."
            else if (file.length() <= 64 * 1024) file.readText(Charsets.UTF_8)
            else "Tệp quá lớn để xem trong ứng dụng (giới hạn 64 KB)."
        }.getOrElse { "Không thể đọc tệp: ${it.message}" }
    }

    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("WORKSPACE", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                Text("Project files", color = White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text("Tệp do Builder tạo bằng công cụ được cấp quyền.", color = Muted, fontSize = 11.sp)
            }
            IconButton(onClick = { refreshKey++ }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh workspace", tint = Cyan)
            }
        }

        Surface(color = Panel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("${files.size} FILES", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text("Vùng lưu trữ riêng của ứng dụng. Agent không thể truy cập tùy tiện vào các thư mục khác trên điện thoại.", color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
            }
        }

        if (files.isEmpty()) {
            Surface(color = Panel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.FolderOpen, null, tint = Violet, modifier = Modifier.size(34.dp))
                    Spacer(Modifier.height(9.dp))
                    Text("Workspace đang trống", color = White, fontWeight = FontWeight.SemiBold)
                    Text("Khi Builder tạo tệp bằng workspace.write, tệp sẽ xuất hiện tại đây.", color = Muted, fontSize = 10.sp, textAlign = TextAlign.Center)
                }
            }
        } else {
            files.forEach { file ->
                Surface(
                    color = Panel,
                    shape = RoundedCornerShape(13.dp),
                    modifier = Modifier.fillMaxWidth().clickable {
                        selectedName = file.name
                    }
                ) {
                    Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Description, null, tint = Violet, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(file.name, color = White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text("${file.length()} bytes", color = Muted, fontSize = 9.sp)
                        }
                        Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
                    }
                }
            }
        }

        if (selectedName != null) {
            Surface(color = Panel2, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(selectedName ?: "", color = Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { selectedName = null }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close file", tint = Muted)
                        }
                    }
                    Text(selectedContent, color = White, fontSize = 11.sp, lineHeight = 17.sp)
                }
            }
        }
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


@Composable
private fun ChatScreen(padding: PaddingValues, viewModel: SwarmViewModel) {
    val messages = viewModel.chatMessages
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()

    LaunchedEffect(messages.size, viewModel.chatBusy) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(if (viewModel.chatBusy) messages.size else messages.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .imePadding()
    ) {
        ChatTopBar(onNewChat = viewModel::startNewUserChat, canStartNewChat = !viewModel.chatBusy)
        HorizontalDivider(color = Color(0xFF202B3E), thickness = 1.dp)
        CreditMeter(balance = viewModel.creditBalance, used = viewModel.creditsUsed)
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            if (viewModel.stages.isNotEmpty()) {
                item(key = "mission_trace") {
                    MissionTraceCard(
                        stages = viewModel.stages.toList(),
                        isRunning = viewModel.running,
                        missionName = viewModel.activeMissionName
                    )
                }
            }
            items(messages.size, key = { messages[it].id }) { index ->
                ChatMessageBubble(messages[index])
            }
            item(key = "typing_indicator") {
                AnimatedVisibility(
                    visible = viewModel.chatBusy,
                    enter = fadeIn() + slideInVertically(initialOffsetY = { it / 3 })
                ) {
                    TypingIndicator(isMissionRunning = viewModel.running)
                }
            }
        }
        ChatComposer(
            value = viewModel.chatDraft,
            onValueChange = { viewModel.chatDraft = it },
            onSend = { viewModel.sendUserChatMessage() },
            agents = viewModel.agentVault.toList(),
            factoryBusy = viewModel.agentFactoryBusy,
            factoryStatus = viewModel.agentFactoryStatus,
            onPickAgent = viewModel::insertAgentMention,
            onCreateAgent = viewModel::createAgentFromTask
        )
    }
}

@Composable
private fun MissionTraceCard(
    stages: List<AgentStage>,
    isRunning: Boolean,
    missionName: String
) {
    var expanded by rememberSaveable(missionName) { mutableStateOf(isRunning) }
    val completed = stages.count { it.status == StageStatus.COMPLETED }
    val failed = stages.count { it.status == StageStatus.FAILED }
    val active = stages.count { it.status == StageStatus.RUNNING }

    Surface(
        color = Panel,
        shape = RoundedCornerShape(15.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .border(1.dp, Color(0xFF2B415A), RoundedCornerShape(15.dp))
    ) {
        Column(Modifier.animateContentSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 13.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Timeline, null, tint = Cyan, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "MISSION TRACE",
                        color = Cyan,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.1.sp
                    )
                    Text(
                        missionName.ifBlank { "Agent activity" },
                        color = White,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    when {
                        isRunning -> "LIVE"
                        failed > 0 -> "CÓ LỖI"
                        else -> "ĐÃ DỪNG"
                    },
                    color = when {
                        isRunning -> Cyan
                        failed > 0 -> Color(0xFFFF8585)
                        else -> Green
                    },
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(6.dp))
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Thu gọn nhật ký" else "Mở nhật ký",
                    tint = Muted
                )
            }
            Row(
                modifier = Modifier.padding(start = 13.dp, end = 13.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("${stages.size} bước", color = Muted, fontSize = 9.sp)
                Text("$completed hoàn tất", color = Green, fontSize = 9.sp)
                if (active > 0) Text("$active đang chạy", color = Cyan, fontSize = 9.sp)
                if (failed > 0) Text("$failed lỗi", color = Color(0xFFFF8585), fontSize = 9.sp)
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 13.dp, end = 13.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    stages.takeLast(6).forEach { stage ->
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(7.dp)
                                        .background(
                                            when (stage.status) {
                                                StageStatus.COMPLETED -> Green
                                                StageStatus.RUNNING -> Cyan
                                                StageStatus.FAILED -> Color(0xFFFF8585)
                                                StageStatus.WAITING -> Muted
                                            },
                                            CircleShape
                                        )
                                )
                                Spacer(Modifier.width(7.dp))
                                Text(stage.agent, color = White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    stage.title,
                                    color = Muted,
                                    fontSize = 9.sp,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    when (stage.status) {
                                        StageStatus.COMPLETED -> "XONG"
                                        StageStatus.RUNNING -> "CHẠY"
                                        StageStatus.FAILED -> "LỖI"
                                        StageStatus.WAITING -> "CHỜ"
                                    },
                                    color = when (stage.status) {
                                        StageStatus.COMPLETED -> Green
                                        StageStatus.RUNNING -> Cyan
                                        StageStatus.FAILED -> Color(0xFFFF8585)
                                        StageStatus.WAITING -> Muted
                                    },
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                stage.detail.take(220),
                                color = Muted,
                                fontSize = 9.sp,
                                lineHeight = 13.sp
                            )
                            if (stage.output.isNotBlank()) {
                                Text(
                                    stage.output.take(900),
                                    color = Color(0xFFB8C7DA),
                                    fontSize = 9.sp,
                                    lineHeight = 13.sp,
                                    maxLines = 8,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Panel2)
                                        .padding(8.dp)
                                )
                            }
                        }
                    }
                    if (stages.size > 6) {
                        Text("Đang hiển thị 6 bước gần nhất.", color = Muted, fontSize = 8.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentRoomScreen(padding: PaddingValues, viewModel: SwarmViewModel) {
    val messages = viewModel.busMessages
    Column(
        modifier = Modifier.fillMaxSize().padding(padding)
            .padding(horizontal = 16.dp, vertical = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF17313A)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Groups, null, tint = Cyan, modifier = Modifier.size(23.dp))
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text("PRIVATE AGENT ROOM", color = Cyan, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                Text("Phòng họp nội bộ", color = White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            }
            Surface(color = if (viewModel.running || viewModel.activeTaskRuns > 0) Color(0xFF15352F) else Panel2, shape = CircleShape) {
                Text(
                    if (viewModel.running || viewModel.activeTaskRuns > 0) "LIVE" else "LOCAL",
                    color = if (viewModel.running || viewModel.activeTaskRuns > 0) Green else Muted,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Surface(color = Panel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(viewModel.activeMissionName.ifBlank { "Chưa có nhiệm vụ" }, color = White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    "Orchestrator quản lý mọi lượt gọi. Agent chỉ trao đổi qua Message Bus, không tự gọi agent khác. Dữ liệu phòng được lưu cục bộ trên thiết bị.",
                    color = Muted, fontSize = 10.sp, lineHeight = 15.sp
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${messages.size} thông điệp", color = Cyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(12.dp))
                    Text("${viewModel.stages.count { it.status == StageStatus.COMPLETED }} lượt xong", color = Green, fontSize = 9.sp)
                    Spacer(Modifier.width(12.dp))
                    Text("${viewModel.activeTaskRuns} task đang chạy", color = Muted, fontSize = 9.sp)
                }
            }
        }
        if (viewModel.stages.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("AGENT STATUS", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(Modifier.height(7.dp))
            viewModel.stages.takeLast(6).forEach { stage ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(7.dp).background(
                            when (stage.status) {
                                StageStatus.COMPLETED -> Green
                                StageStatus.RUNNING -> Cyan
                                StageStatus.FAILED -> Color(0xFFFF8585)
                                else -> Muted
                            }, CircleShape
                        )
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stage.agent, color = White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(7.dp))
                    Text(stage.title, color = Muted, fontSize = 9.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stage.status.name, color = when (stage.status) {
                        StageStatus.COMPLETED -> Green
                        StageStatus.RUNNING -> Cyan
                        StageStatus.FAILED -> Color(0xFFFF8585)
                        else -> Muted
                    }, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("MESSAGE STREAM", color = White, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(Modifier.weight(1f))
            Text("COMMANDER CONTROLLED", color = Violet, fontSize = 8.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        if (messages.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Forum, null, tint = Muted, modifier = Modifier.size(34.dp))
                    Text("Phòng họp đang chờ nhiệm vụ đầu tiên.", color = White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("Mở Mission Control để khởi chạy nhóm agent.", color = Muted, fontSize = 10.sp)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                items(messages, key = { it.id }) { message ->
                    Surface(
                        color = if (message.sender == "Commander") Color(0xFF242344) else Panel,
                        shape = RoundedCornerShape(13.dp),
                        modifier = Modifier.fillMaxWidth()
                            .border(1.dp, if (message.sender == "Commander") Violet.copy(alpha = 0.22f) else Color(0xFF34415B).copy(alpha = 0.55f), RoundedCornerShape(13.dp))
                            .animateContentSize()
                    ) {
                        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(message.sender.uppercase(), color = if (message.sender == "Commander") Violet else Cyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.width(6.dp))
                                Icon(Icons.Rounded.ArrowForward, null, tint = Muted, modifier = Modifier.size(11.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(message.recipient.uppercase(), color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.weight(1f))
                                Text(android.text.format.DateFormat.format("HH:mm:ss", message.createdAt).toString(), color = Muted, fontSize = 8.sp)
                            }
                            Text(message.content, color = White, fontSize = 11.sp, lineHeight = 16.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CreditMeter(balance: Int, used: Int) {
    val fraction = (balance.toFloat() / 1000f).coerceIn(0f, 1f)
    Column(
        modifier = Modifier.fillMaxWidth()
            .background(Color(0xFF0D1523))
            .padding(horizontal = 18.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Bolt, null, tint = Color(0xFFFFD479), modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
            Text("CREDIT DEMO", color = Color(0xFFFFD479), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(Modifier.weight(1f))
            Text("$balance CR", color = White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Text("Đã dùng $used", color = Muted, fontSize = 9.sp)
        }
        Box(
            modifier = Modifier.fillMaxWidth().height(5.dp)
                .clip(CircleShape).background(Color(0xFF273248))
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(fraction).fillMaxHeight()
                    .clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(Violet, Cyan)))
            )
        }
        Text(
            "1 CR / lần gọi tool được cấp quyền · Demo: không thanh toán, không khóa tác vụ.",
            color = Color(0xFF75839B), fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ChatTopBar(onNewChat: () -> Unit, canStartNewChat: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(14.dp))
                .background(Brush.linearGradient(listOf(Violet, Color(0xFF5B7CFA)))),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Hub, null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Overmind", color = White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).background(Cyan, CircleShape))
                Spacer(Modifier.width(6.dp))
                Text("Một cuộc trò chuyện · cả đội AI phía sau", color = Muted, fontSize = 10.sp)
            }
        }
        IconButton(onClick = onNewChat, enabled = canStartNewChat) {
            Icon(Icons.Rounded.Add, contentDescription = "New chat", tint = White)
        }
    }
}

@Composable
private fun ChatMessageBubble(message: UserChatMessage) {
    var appeared by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(message.id) { appeared = true }

    AnimatedVisibility(
        visible = appeared,
        enter = fadeIn() + slideInVertically(initialOffsetY = { it / 5 })
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = if (message.fromUser) Alignment.End else Alignment.Start
        ) {
            if (!message.fromUser) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 2.dp, bottom = 7.dp)
                ) {
                    Box(
                        Modifier.size(23.dp).clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF292544)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, null, tint = Violet, modifier = Modifier.size(14.dp))
                    }
                    Spacer(Modifier.width(7.dp))
                    Text("OVERMIND", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.width(7.dp))
                    Text("·  ${message.time}", color = Color(0xFF65728A), fontSize = 8.sp)
                }
            }

            Surface(
                color = if (message.fromUser) Color(0xFF34305E) else Panel,
                shape = RoundedCornerShape(
                    topStart = 19.dp,
                    topEnd = 19.dp,
                    bottomStart = if (message.fromUser) 19.dp else 6.dp,
                    bottomEnd = if (message.fromUser) 6.dp else 19.dp
                ),
                modifier = Modifier.widthIn(max = 310.dp)
                    .then(if (message.fromUser) Modifier.border(1.dp, Color(0xFF514A86), RoundedCornerShape(19.dp)) else Modifier)
            ) {
                Text(
                    message.text,
                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 12.dp),
                    color = White,
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
            }

            if (message.fromUser) {
                Text(
                    message.time,
                    color = Color(0xFF65728A),
                    fontSize = 8.sp,
                    modifier = Modifier.padding(top = 5.dp, end = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun TypingIndicator(isMissionRunning: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(23.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF292544)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = Violet, modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.width(9.dp))
        Surface(color = Panel, shape = RoundedCornerShape(15.dp)) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = Cyan
                )
                Spacer(Modifier.width(4.dp))
                val typingTransition = rememberInfiniteTransition(label = "typing-dots")
                repeat(3) { index ->
                    val alpha by typingTransition.animateFloat(
                        initialValue = 0.25f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 460, delayMillis = index * 120),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "typing-dot-$index"
                    )
                    Box(Modifier.size(5.dp).background(Cyan.copy(alpha = alpha), CircleShape))
                }
                Spacer(Modifier.width(4.dp))
                Text(if (isMissionRunning) "Đang điều phối đội agent…" else "Overmind đang suy nghĩ…", color = Muted, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun ChatComposer(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    agents: List<AgentDefinition>,
    factoryBusy: Boolean,
    factoryStatus: String,
    onPickAgent: (AgentDefinition) -> Unit,
    onCreateAgent: (String) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    var agentMenuExpanded by remember { mutableStateOf(false) }
    var createAgentDialog by remember { mutableStateOf(false) }
    var agentTaskDraft by remember { mutableStateOf("") }
    val sendInteractionSource = remember { MutableInteractionSource() }
    val sendPressed by sendInteractionSource.collectIsPressedAsState()
    val sendScale by animateFloatAsState(
        targetValue = when {
            sendPressed -> 0.82f
            value.isNotBlank() -> 1f
            else -> 0.92f
        },
        animationSpec = spring(dampingRatio = 0.48f, stiffness = 560f),
        label = "sendButtonScale"
    )

    Column(
        modifier = Modifier.fillMaxWidth()
            .background(Color(0xFF0C1320))
            .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 9.dp)
    ) {
        Surface(
            color = Panel,
            shape = RoundedCornerShape(23.dp),
            modifier = Modifier.fillMaxWidth()
                .border(
                    width = if (focused) 1.3.dp else 1.dp,
                    color = if (focused) Violet.copy(alpha = 0.85f) else Color(0xFF2A374D),
                    shape = RoundedCornerShape(23.dp)
                )
                .animateContentSize()
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused }
                        .animateContentSize(),
                    placeholder = {
                        Text("Nhắn tin cho Overmind...", color = Muted, fontSize = 13.sp)
                    },
                    minLines = 1,
                    maxLines = 5,
                    shape = RoundedCornerShape(15.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        cursorColor = Cyan,
                        focusedTextColor = White,
                        unfocusedTextColor = White
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        OutlinedButton(
                            onClick = { agentMenuExpanded = true },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Cyan)
                        ) {
                            Text("@", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                            Spacer(Modifier.width(4.dp))
                            Text("AGENTS · ${agents.size}", fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                        DropdownMenu(expanded = agentMenuExpanded, onDismissRequest = { agentMenuExpanded = false }) {
                            if (agents.isEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("Chưa có agent được lưu") },
                                    onClick = { agentMenuExpanded = false }
                                )
                            }
                            agents.forEach { agent ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(agent.name, fontWeight = FontWeight.SemiBold)
                                            Text(agent.description, fontSize = 10.sp, color = Muted, maxLines = 2)
                                        }
                                    },
                                    onClick = {
                                        onPickAgent(agent)
                                        agentMenuExpanded = false
                                    }
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(if (factoryBusy) "Đang tạo chuyên gia..." else "＋ Tạo agent mới · 50 CR") },
                                enabled = !factoryBusy,
                                onClick = {
                                    agentMenuExpanded = false
                                    agentTaskDraft = ""
                                    createAgentDialog = true
                                }
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    androidx.compose.material3.FilledIconButton(
                        onClick = onSend,
                        enabled = value.isNotBlank(),
                        modifier = Modifier.size(39.dp).graphicsLayerCompatScale(sendScale),
                        interactionSource = sendInteractionSource,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = Violet,
                            contentColor = Color.White,
                            disabledContainerColor = Color(0xFF30384A),
                            disabledContentColor = Color(0xFF78849A)
                        )
                    ) {
                        Icon(Icons.Rounded.ArrowUpward, contentDescription = "Send", modifier = Modifier.size(19.dp))
                    }
                }
            }
        }
        if (factoryStatus.isNotBlank()) {
            Text(
                factoryStatus,
                color = if (factoryStatus.startsWith("Đã tạo")) Green else Muted,
                fontSize = 9.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            )
        }
        Text(
            "Overmind có thể mắc lỗi. Kiểm tra thông tin quan trọng.",
            color = Color(0xFF59677F),
            fontSize = 9.sp,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }

    if (createAgentDialog) {
        AlertDialog(
            onDismissRequest = { if (!factoryBusy) createAgentDialog = false },
            title = { Text("Tạo chuyên gia AI") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Mô tả công việc hoặc chuyên môn cần có. Factory sẽ thiết kế hồ sơ agent và lưu vào Agent Vault.", color = Muted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = agentTaskDraft,
                        onValueChange = { agentTaskDraft = it.take(6000) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 5,
                        placeholder = { Text("Ví dụ: chuyên gia kiểm tra kiến trúc Android và Kotlin...") }
                    )
                    Text("Chi phí: 50 CR khi lưu thành công. Agent mới chỉ có quyền hội thoại, không có quyền công cụ.", color = Cyan, fontSize = 10.sp)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onCreateAgent(agentTaskDraft)
                        createAgentDialog = false
                    },
                    enabled = agentTaskDraft.isNotBlank() && !factoryBusy
                ) { Text("Tạo agent") }
            },
            dismissButton = {
                TextButton(onClick = { createAgentDialog = false }, enabled = !factoryBusy) { Text("Hủy") }
            }
        )
    }
}

private fun Modifier.graphicsLayerCompatScale(scale: Float): Modifier =
    this.then(Modifier.graphicsLayer(scaleX = scale, scaleY = scale))
