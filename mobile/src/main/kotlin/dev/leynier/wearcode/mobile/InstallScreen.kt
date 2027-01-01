package dev.leynier.wearcode.mobile

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private const val CODE_LENGTH = 6

/** One page from "nothing on the watch" to "installed": what to tap on the watch, then its code. */
@Composable
fun InstallScreen(model: InstallModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val state by model.state.collectAsStateWithLifecycle()
    val pairing by model.pairing.collectAsStateWithLifecycle()
    val debugging by model.debugging.collectAsStateWithLifecycle()
    var code by rememberSaveable { mutableStateOf("") }
    var manual by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("") }
    var badAddress by rememberSaveable { mutableStateOf(false) }
    var allowed by rememberSaveable { mutableStateOf(localNetworkAllowed(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }

    val working = state is InstallState.Working
    val known = model.lastHost?.let { host -> debugging.values.any { it.host == host } } == true
    val needsCode = !(known || (manual && address.isBlank() && port.isNotBlank() && model.lastHost != null))

    BackHandler(enabled = !working) { model.reset(); onClose() }
    // The user looks at the watch for most of this, and Android stops the search when the screen goes off.
    val view = LocalView.current
    DisposableEffect(allowed) {
        view.keepScreenOn = true
        if (allowed) model.startSearching() else permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        onDispose {
            view.keepScreenOn = false
            model.stopSearching()
        }
    }

    fun install(replace: Boolean = false) {
        val target = address.trim().takeIf { manual && it.isNotEmpty() }?.let { parseEndpoint(it) ?: run { badAddress = true; return } }
        badAddress = false
        val typed = if (manual) ManualAddress(target, port.trim().toIntOrNull()) else null
        model.install(code.takeIf { needsCode && !replace }, typed, replace)
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.setup_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when (val now = state) {
            InstallState.Done -> DonePanel { model.reset(); onClose() }
            is InstallState.Working -> WorkingPanel(now)
            else -> {
                if (now is InstallState.Failed) FailedPanel(now) { install(replace = true) }
                Panel {
                    GuideStep(1, R.string.setup_wifi_title, R.string.setup_wifi, R.string.setup_wifi_where)
                    TextButton(onClick = { openHotspotSettings(context) }, modifier = Modifier.padding(start = 28.dp)) { Text(stringResource(R.string.setup_hotspot)) }
                    GuideStep(2, R.string.setup_developer_title, R.string.setup_developer, R.string.setup_developer_where)
                    GuideStep(3, R.string.setup_debugging_title, R.string.setup_debugging, R.string.setup_debugging_where)
                    if (needsCode) GuideStep(4, R.string.setup_code_title, R.string.setup_code, null)
                }
                Panel {
                    if (allowed) {
                        SearchLine(if (known) stringResource(R.string.setup_known) else pairing.values.firstOrNull()?.let { stringResource(R.string.setup_found, it.host) })
                    } else {
                        Text(stringResource(R.string.setup_permission), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) }) { Text(stringResource(R.string.setup_allow)) }
                    }
                    val reachable = known || pairing.isNotEmpty() || manual
                    val ready = reachable && (!needsCode || code.length == CODE_LENGTH)
                    if (needsCode) {
                        OutlinedTextField(
                            value = code,
                            onValueChange = { typed -> code = typed.filter(Char::isDigit).take(CODE_LENGTH) },
                            label = { Text(stringResource(R.string.setup_code_label)) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.headlineMedium.copy(textAlign = TextAlign.Center, letterSpacing = 6.sp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { if (ready) install() }),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        )
                    }
                    Button(
                        onClick = { install() },
                        enabled = ready,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(56.dp),
                    ) { Text(stringResource(R.string.install_on_watch), style = MaterialTheme.typography.titleMedium) }
                    TextButton(onClick = { manual = !manual }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text(stringResource(if (manual) R.string.setup_manual_hide else R.string.setup_manual))
                    }
                    AnimatedVisibility(manual) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = address,
                                onValueChange = { address = it; badAddress = false },
                                label = { Text(stringResource(R.string.setup_pair_address)) },
                                placeholder = { Text("192.168.43.12:37251") },
                                supportingText = if (badAddress) { { Text(stringResource(R.string.fail_address)) } } else null,
                                isError = badAddress,
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = port,
                                onValueChange = { typed -> port = typed.filter(Char::isDigit).take(5) },
                                label = { Text(stringResource(R.string.setup_debug_port)) },
                                supportingText = { Text(stringResource(R.string.setup_debug_port_hint)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideStep(number: Int, title: Int, text: Int, where: Int?) {
    StepRow(number) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (where != null) Text(stringResource(where), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** [found] is null while still searching. */
@Composable
private fun SearchLine(found: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (found == null) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = Success, modifier = Modifier.size(22.dp))
        }
        Text(found ?: stringResource(R.string.setup_searching), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun WorkingPanel(state: InstallState.Working) = Panel {
    Text(stringResource(state.step), style = MaterialTheme.typography.titleMedium)
    val bar = Modifier.fillMaxWidth().padding(vertical = 14.dp)
    if (state.progress != null) LinearProgressIndicator(progress = { state.progress }, modifier = bar) else LinearProgressIndicator(modifier = bar)
    Text(stringResource(R.string.work_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DonePanel(onNext: () -> Unit) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = Success, modifier = Modifier.size(32.dp))
        Column {
            Text(stringResource(R.string.done_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.done_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Button(onClick = onNext, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(56.dp)) {
        Text(stringResource(R.string.done_next), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun FailedPanel(state: InstallState.Failed, onReplace: () -> Unit) = Panel {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_error), contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(28.dp))
        Text(if (state.detail != null) stringResource(state.message, state.detail) else stringResource(state.message), style = MaterialTheme.typography.bodyLarge)
    }
    if (state.canReplace) TextButton(onClick = onReplace, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.fail_replace)) }
}

/** "192.168.43.12:37251" as shown on the watch. */
internal fun parseEndpoint(text: String): Endpoint? {
    val host = text.trim().substringBeforeLast(':', "")
    val port = text.trim().substringAfterLast(':').toIntOrNull() ?: return null
    val octets = host.split('.').map { it.toIntOrNull() ?: return null }
    return if (octets.size == 4 && octets.all { it in 0..255 } && port in 1..65535) Endpoint(host, port) else null
}

private fun localNetworkAllowed(context: Context): Boolean =
    Build.VERSION.SDK_INT < 37 || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

/** The hotspot page has no public name; the network settings are one tap away from it. */
private fun openHotspotSettings(context: Context) {
    for (action in listOf("android.settings.TETHER_SETTINGS", Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_SETTINGS)) {
        if (runCatching { context.startActivity(Intent(action)) }.isSuccess) return
    }
}
