package dev.voxt.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.voxt.android.BuildConfig
import kotlinx.coroutines.launch

enum class VoxtDestination(val title: String) {
    HOME("首页"), MODELS("本地模型"), AI_SERVICE("语言模型"), HISTORY("历史"), DICTIONARY("词典"), TRANSCRIPTION("转录"), SETTINGS("设置"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoxtNavShell(state: VoxtUiState, onAction: (VoxtAction) -> Unit, modifier: Modifier = Modifier) {
    var selectedName by rememberSaveable { mutableStateOf(VoxtDestination.HOME.name) }
    val selected = VoxtDestination.valueOf(selectedName)
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val tokens = LocalVoxtTokens.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        val expanded = maxWidth >= 840.dp
        val navigation: @Composable () -> Unit = {
            Column(Modifier.width(240.dp).fillMaxHeight().padding(12.dp)) {
                Text("Voxt", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(16.dp))
                val groups = listOf(
                    "" to listOf(VoxtDestination.HOME, VoxtDestination.HISTORY),
                    "功能" to listOf(VoxtDestination.TRANSCRIPTION),
                    "资源" to listOf(VoxtDestination.MODELS, VoxtDestination.AI_SERVICE, VoxtDestination.DICTIONARY),
                )
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    groups.forEachIndexed { index, (title, destinations) ->
                        if (index > 0) {
                            Spacer(Modifier.height(12.dp))
                            HorizontalDivider()
                        }
                        if (title.isNotEmpty()) Text(title, color = tokens.text2,
                            style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(12.dp))
                        destinations.forEach { destination ->
                            NavigationDrawerItem(
                                label = { Text(destination.title) }, selected = selected == destination,
                                shape = RoundedCornerShape(tokens.controlRadius),
                                colors = NavigationDrawerItemDefaults.colors(
                                    selectedContainerColor = tokens.pressed, unselectedContainerColor = tokens.sidebar,
                                    selectedTextColor = tokens.text, unselectedTextColor = tokens.text2,
                                ),
                                onClick = { selectedName = destination.name; scope.launch { drawer.close() } },
                            )
                        }
                    }
                }
                HorizontalDivider()
                NavigationDrawerItem(
                    label = { Text("设置") }, selected = selected == VoxtDestination.SETTINGS,
                    shape = RoundedCornerShape(tokens.controlRadius),
                    colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = tokens.pressed,
                        unselectedContainerColor = tokens.sidebar, selectedTextColor = tokens.text,
                        unselectedTextColor = tokens.text2),
                    onClick = { selectedName = VoxtDestination.SETTINGS.name; scope.launch { drawer.close() } },
                )
                Text("Voxt ${BuildConfig.VERSION_NAME}", color = tokens.text3,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
            }
        }
        val content: @Composable () -> Unit = {
            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                bottomBar = {
                    if (!expanded) Column {
                        HorizontalDivider()
                        NavigationBar(containerColor = tokens.bg, tonalElevation = 0.dp) {
                            listOf(VoxtDestination.HOME to "⌂", VoxtDestination.HISTORY to "◷",
                                VoxtDestination.TRANSCRIPTION to "≋", VoxtDestination.DICTIONARY to "Aa",
                                VoxtDestination.MODELS to "▣").forEach { (destination, icon) ->
                                NavigationBarItem(
                                    selected = selected == destination, onClick = { selectedName = destination.name },
                                    icon = { Text(icon) }, label = { Text(if (destination == VoxtDestination.MODELS) "模型" else destination.title) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = tokens.text, selectedTextColor = tokens.text,
                                        indicatorColor = tokens.pressed, unselectedIconColor = tokens.text2,
                                        unselectedTextColor = tokens.text2,
                                    ),
                                )
                            }
                        }
                    }
                },
                topBar = {
                    TopAppBar(
                        title = { Text(selected.title) },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = tokens.bg),
                        navigationIcon = {
                            if (!expanded) IconButton(
                                onClick = { scope.launch { drawer.open() } },
                                modifier = Modifier.semantics { contentDescription = "打开导航" },
                            ) { Text("☰") }
                        },
                    )
                },
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                    state.notice?.let { Text(it, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
                    Box(Modifier.weight(1f)) {
                        when (selected) {
                            VoxtDestination.HOME -> HomeScreen(state, onAction)
                            VoxtDestination.MODELS -> ModelsScreen(state.models, state.repositoriesConnected, onAction)
                            VoxtDestination.AI_SERVICE -> AiServiceScreen(state.aiService, state.repositoriesConnected, onAction)
                            VoxtDestination.HISTORY -> HistoryScreen(state.history, state.repositoriesConnected, onAction)
                            VoxtDestination.DICTIONARY -> DictionaryScreen(state.dictionary, state.repositoriesConnected, onAction)
                            VoxtDestination.TRANSCRIPTION -> SettingsScreen(state.privacy, state.repositoriesConnected, onAction, transcriptionOnly = true)
                            VoxtDestination.SETTINGS -> SettingsScreen(state.privacy, state.repositoriesConnected, onAction)
                        }
                    }
                }
            }
        }
        if (expanded) {
            PermanentNavigationDrawer(drawerContent = { PermanentDrawerSheet(drawerContainerColor = tokens.sidebar, drawerTonalElevation = 0.dp) { navigation() } }, content = content)
        } else {
            ModalNavigationDrawer(drawerState = drawer, drawerContent = { ModalDrawerSheet(drawerContainerColor = tokens.sidebar, drawerTonalElevation = 0.dp) { navigation() } }, content = content)
        }
    }
}
