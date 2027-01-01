package dev.leynier.wearcode.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import dev.leynier.wearcode.alerts.AlertCenter
import dev.leynier.wearcode.core.domain.MediaSource
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.leynier.wearcode.data.LocalNetwork
import dev.leynier.wearcode.repository
import dev.leynier.wearcode.update.SelfUpdate
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController

class MainActivity : ComponentActivity() {
    private val deepLink = mutableStateOf<List<String>?>(null)

    private val localNetworkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // The repository retries its connections; LAN servers only become reachable once granted.
        if (granted) repository.onForeground()
        asking.value = false
    }

    /** Android shows one permission question at a time. */
    private val asking = mutableStateOf(false)
    private val alertPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { asking.value = false }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        deepLink.value = routesFrom(intent)
        if (!LocalNetwork.permissionGranted(this)) {
            asking.value = true
            localNetworkPermission.launch(LocalNetwork.PERMISSION)
        }
        setContent {
            WearTheme {
                AppScaffold {
                    val nav = rememberSwipeDismissableNavController()
                    val target = deepLink.value
                    LaunchedEffect(target) {
                        if (target != null) {
                            target.forEach { nav.navigate(it) }
                            deepLink.value = null
                        }
                    }
                    // Asked once, when there is a server to hear from; Settings offers it again.
                    val servers by repository.environments.collectAsStateWithLifecycle()
                    LaunchedEffect(servers.isNotEmpty(), asking.value) {
                        if (servers.isEmpty() || asking.value || !AlertCenter.askFirstTime(this@MainActivity)) return@LaunchedEffect
                        asking.value = true
                        alertPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                    // Links in messages open a chooser: the phone, or a browser on the watch if there is one.
                    androidx.compose.runtime.CompositionLocalProvider(LocalLinkHandler provides { url -> nav.navigate(Routes.link(url)) }) {
                        WearNavHost(nav)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Only a visible app may show the system's "update this app?" screen.
        SelfUpdate.takeConfirmation()?.let { runCatching { startActivity(it) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        deepLink.value = routesFrom(intent)
    }

    /** Tiles and complications open a thread, the new-thread flow, or a voice reply (over its thread, so back lands there). */
    private fun routesFrom(intent: Intent?): List<String>? {
        val env = intent?.getStringExtra(EXTRA_ENVIRONMENT)
        val thread = intent?.getStringExtra(EXTRA_THREAD)
        return when (intent?.getStringExtra(EXTRA_ROUTE)) {
            ROUTE_NEW_THREAD -> listOf(Routes.NEW_TASK)
            ROUTE_PAIR -> intent.getStringExtra(EXTRA_PAIRING_LINK)?.let { link ->
                PairingHandoff.link = link
                listOf(Routes.add())
            }
            ROUTE_VOICE_REPLY -> if (env != null && thread != null) listOf(Routes.thread(env, thread), Routes.voice(env, VoiceTarget.Reply(thread))) else null
            else -> if (env != null && thread != null) listOf(Routes.thread(env, thread)) else null
        }
    }

    companion object {
        const val EXTRA_ENVIRONMENT = "environmentId"
        const val EXTRA_THREAD = "threadId"
        const val EXTRA_ROUTE = "route"
        const val EXTRA_PAIRING_LINK = "pairingLink"
        const val ROUTE_PAIR = "pair"
        const val ROUTE_NEW_THREAD = "newthread"
        const val ROUTE_VOICE_REPLY = "voice"
    }
}

/**
 * A pairing link handed over by the installer (`adb shell am start`). It only fills in the pairing
 * screen: any app can start this activity, so the user still checks the address and taps Pair.
 * Kept in memory, never in the navigation state, because it carries a one-time code.
 */
object PairingHandoff {
    var link: String? = null

    fun take(): String? = link.also { link = null }
}

object Routes {
    const val HOME = "home"
    const val SERVERS = "servers"
    const val NEW_TASK = "newtask"
    const val PICK_MACHINE = "newtask/pick"
    fun add(environmentId: String? = null) = if (environmentId == null) "add" else "add?env=$environmentId"
    fun thread(env: String, thread: String) = "thread/$env/$thread"
    fun message(env: String, thread: String) = "message/$env/$thread"
    fun snooze(env: String, thread: String) = "snooze/$env/$thread"
    fun menu(env: String, thread: String) = "menu/$env/$thread"
    fun projects(env: String) = "projects/$env"
    fun confirmTask(env: String, project: String) = "confirm/$env/$project"
    fun modelSettings(env: String, key: String) = "model/$env/${android.net.Uri.encode(key)}"
    fun models(env: String, key: String) = "models/$env/${android.net.Uri.encode(key)}"
    fun option(env: String, key: String, option: String) = "option/$env/${android.net.Uri.encode(key)}/${android.net.Uri.encode(option)}"
    fun link(url: String) = "link/${android.net.Uri.encode(url)}"
    fun picture(env: String, thread: String, source: MediaSource, label: String) =
        "picture/$env/$thread/${android.net.Uri.encode(source.encode())}?label=${android.net.Uri.encode(label)}"
    fun questions(env: String, thread: String, page: String, title: String) =
        "questions/$env/$thread/${android.net.Uri.encode(page)}?title=${android.net.Uri.encode(title)}"
    fun agents(env: String, thread: String) = "agents/$env/$thread"
    fun customSnooze(env: String, thread: String) = "customsnooze/$env/$thread"
    fun voice(env: String, target: VoiceTarget) = "voice/$env/${android.net.Uri.encode(target.encode())}"
}

@Composable
private fun WearNavHost(nav: NavHostController) {
    val envThread = listOf(navArgument("env") { type = NavType.StringType }, navArgument("thread") { type = NavType.StringType })
    SwipeDismissableNavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) { HomeScreen(nav) }
        composable(Routes.SERVERS) { ServersScreen(nav) }
        composable("add") { AddServerScreen(nav, null) }
        composable("add?env={env}", arguments = listOf(navArgument("env") { type = NavType.StringType; nullable = true })) {
            AddServerScreen(nav, it.arguments?.getString("env"))
        }
        composable("thread/{env}/{thread}", arguments = envThread) {
            ThreadScreen(nav, it.arguments!!.getString("env")!!, it.arguments!!.getString("thread")!!)
        }
        composable("message/{env}/{thread}", arguments = envThread) {
            MessageScreen(nav, it.arguments!!.getString("env")!!, it.arguments!!.getString("thread")!!)
        }
        composable("menu/{env}/{thread}", arguments = envThread) {
            ThreadMenuScreen(nav, it.arguments!!.getString("env")!!, it.arguments!!.getString("thread")!!)
        }
        composable("snooze/{env}/{thread}", arguments = envThread) {
            SnoozeScreen(nav, it.arguments!!.getString("env")!!, it.arguments!!.getString("thread")!!)
        }
        composable(Routes.NEW_TASK) { NewTaskServerScreen(nav) }
        composable(Routes.PICK_MACHINE) { NewTaskServerScreen(nav, pick = true) }
        composable("projects/{env}", arguments = listOf(navArgument("env") { type = NavType.StringType })) {
            NewTaskProjectScreen(nav, it.arguments!!.getString("env")!!)
        }
        val envKey = listOf(navArgument("env") { type = NavType.StringType }, navArgument("key") { type = NavType.StringType })
        composable("model/{env}/{key}", arguments = envKey) { ModelSettingsScreen(nav, it.arguments!!.getString("env")!!, it.arguments!!.getString("key")!!) }
        composable("models/{env}/{key}", arguments = envKey) { ModelListScreen(nav, it.arguments!!.getString("env")!!, it.arguments!!.getString("key")!!) }
        composable("option/{env}/{key}/{option}", arguments = envKey + navArgument("option") { type = NavType.StringType }) {
            OptionChoiceScreen(nav, it.arguments!!.getString("env")!!, it.arguments!!.getString("key")!!, it.arguments!!.getString("option")!!)
        }
        composable("voice/{env}/{target}", arguments = listOf(navArgument("env") { type = NavType.StringType }, navArgument("target") { type = NavType.StringType })) {
            VoiceScreen(nav, it.arguments!!.getString("env")!!, VoiceTarget.decode(it.arguments!!.getString("target")!!))
        }
        composable("link/{url}", arguments = listOf(navArgument("url") { type = NavType.StringType })) { LinkScreen(nav, it.arguments!!.getString("url")!!) }
        composable(
            "picture/{env}/{thread}/{source}?label={label}",
            arguments = envThread + navArgument("source") { type = NavType.StringType } + navArgument("label") { type = NavType.StringType; defaultValue = "" },
        ) {
            val source = MediaSource.decode(it.arguments!!.getString("source")!!) ?: return@composable
            PictureScreen(nav, it.arguments!!.getString("env")!!, it.arguments!!.getString("thread")!!, source, it.arguments!!.getString("label").orEmpty())
        }
        composable(
            "questions/{env}/{thread}/{page}?title={title}",
            arguments = envThread + navArgument("page") { type = NavType.StringType } + navArgument("title") { type = NavType.StringType; defaultValue = "" },
        ) {
            val arguments = it.arguments!!
            QuestionnaireScreen(nav, arguments.getString("env")!!, arguments.getString("thread")!!, arguments.getString("page")!!, arguments.getString("title").orEmpty())
        }
        composable("agents/{env}/{thread}", arguments = envThread) { SubagentsScreen(nav, it.arguments!!.getString("env")!!, it.arguments!!.getString("thread")!!) }
        composable("customsnooze/{env}/{thread}", arguments = envThread) { CustomSnoozeScreen(nav, it.arguments!!.getString("env")!!, it.arguments!!.getString("thread")!!) }
        composable("confirm/{env}/{project}", arguments = listOf(navArgument("env") { type = NavType.StringType }, navArgument("project") { type = NavType.StringType })) {
            NewTaskConfirmScreen(nav, it.arguments!!.getString("env")!!, it.arguments!!.getString("project")!!)
        }
    }
}

/** A scrolling screen with rotary support, `TimeText` and an optional edge button. */
@Composable
fun ScreenList(
    edgeButton: (@Composable BoxScope.() -> Unit)? = null,
    /** When this changes (e.g. data arrives), jump back to the top so urgent rows are not left above the fold. */
    scrollToTopKey: Any? = null,
    /** The row in the middle of the screen at first. */
    startAt: Int = 0,
    content: TransformingLazyColumnScope.() -> Unit,
) {
    val state = rememberTransformingLazyColumnState(initialAnchorItemIndex = startAt)
    LaunchedEffect(scrollToTopKey) {
        if (scrollToTopKey != null) state.scrollToItem(0)
    }
    if (edgeButton != null) {
        ScreenScaffold(scrollState = state, edgeButton = edgeButton) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding, modifier = Modifier.fillMaxSize(), content = content)
        }
    } else {
        ScreenScaffold(scrollState = state) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding, modifier = Modifier.fillMaxSize(), content = content)
        }
    }
}
