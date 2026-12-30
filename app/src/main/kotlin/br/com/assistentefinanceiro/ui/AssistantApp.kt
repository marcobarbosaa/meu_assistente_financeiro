package br.com.assistentefinanceiro.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.assistentefinanceiro.DataState
import br.com.assistentefinanceiro.MainViewModel
import br.com.assistentefinanceiro.R
import br.com.assistentefinanceiro.security.SecuritySettings

private enum class Destination(
    val route: String,
    @StringRes val title: Int,
    @DrawableRes val icon: Int,
) {
    Home("home", R.string.nav_home, R.drawable.ic_home),
    Transactions("transactions", R.string.nav_transactions, R.drawable.ic_transactions),
    Planning("planning", R.string.nav_planning, R.drawable.ic_planning),
    Analysis("analysis", R.string.nav_analysis, R.drawable.ic_analysis),
    Settings("settings", R.string.nav_settings, R.drawable.ic_settings),
}

/** Rotas: o nome de um destino, ou "nome/id" para um formulário (id 0 = novo). */
class Navigator(val open: (String) -> Unit, val back: () -> Unit)

@Composable
fun AssistantApp(
    viewModel: MainViewModel,
    security: SecuritySettings,
    onPickBackup: () -> Unit,
    onPickStatement: () -> Unit,
) {
    var stack by rememberSaveable { mutableStateOf(arrayListOf(Destination.Home.route)) }
    val saved = rememberSaveableStateHolder()
    val route = stack.last()

    fun pop() {
        if (stack.size > 1) {
            saved.removeState(stack.last())
            stack = ArrayList(stack.dropLast(1))
        }
    }
    val navigator = Navigator(open = { stack = ArrayList(stack + it) }, back = ::pop)
    BackHandler(enabled = stack.size > 1) { pop() }
    LaunchedEffect(viewModel.closeForm) {
        if (viewModel.closeForm) {
            viewModel.closeForm = false
            pop()
        }
    }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel.message) {
        viewModel.message?.let {
            snackbar.showSnackbar(it)
            viewModel.message = null
        }
    }

    val state by viewModel.state.collectAsStateWithLifecycle()
    val current = Destination.entries.firstOrNull { it.route == route }

    Scaffold(
        // safeDrawing inclui o recorte da câmera, que importa com o aparelho deitado.
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (current != null) {
                BottomBar(current) { target ->
                    stack = ArrayList(listOf(Destination.Home.route, target.route).distinct())
                }
            }
        },
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding()) {
            when (val data = state) {
                DataState.Loading -> Unit
                is DataState.Failed -> Screen(title = "Dados indisponíveis") { Muted(data.message) }
                is DataState.Ready -> saved.SaveableStateProvider(route) {
                    Route(route, data.ledger, viewModel, security, navigator, onPickBackup, onPickStatement)
                }
            }
        }
    }
}

@Composable
private fun BottomBar(current: Destination, onSelect: (Destination) -> Unit) {
    // A barra do Material divide a largura em partes iguais e corta "Planejamento" em 360 dp.
    // Aqui cada item usa a largura do próprio rótulo, e só a barra limita a ampliação da fonte.
    val density = LocalDensity.current
    // Em telas estreitas os cinco rótulos ampliados encostariam uns nos outros.
    val narrow = with(density) { LocalWindowInfo.current.containerSize.width.toDp() } < 360.dp
    val maxScale = if (narrow) 1f else MAX_BAR_FONT_SCALE
    val barDensity = Density(density.density, density.fontScale.coerceAtMost(maxScale))
    CompositionLocalProvider(LocalDensity provides barDensity) {
        Column(
            Modifier.windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            ),
        ) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                Destination.entries.forEach { destination ->
                    BarItem(destination, destination == current, onClick = { onSelect(destination) })
                }
            }
        }
    }
}

@Composable
private fun BarItem(destination: Destination, selected: Boolean, onClick: () -> Unit) {
    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = Modifier
            .selectable(selected = selected, onClick = onClick, role = Role.Tab)
            .widthIn(min = 48.dp)
            .heightIn(min = 64.dp)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(painterResource(destination.icon), contentDescription = null, tint = color)
        Text(
            text = stringResource(destination.title),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private const val MAX_BAR_FONT_SCALE = 1.15f
