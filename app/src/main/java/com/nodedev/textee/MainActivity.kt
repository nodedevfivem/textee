package com.nodedev.textee

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.provider.Telephony
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Inbox : Screen
    data object New : Screen
    data class Chat(val thread: Long, val address: String) : Screen
}

class Vm(private val app: Application) : AndroidViewModel(app) {
    var isDefault by mutableStateOf(Sms.isDefault(app)); private set
    var screen by mutableStateOf<Screen>(Screen.Inbox); private set
    var convos by mutableStateOf<List<Convo>?>(null); private set
    var msgs by mutableStateOf<List<Msg>?>(null); private set
    var sims by mutableStateOf<List<Sim>>(emptyList()); private set
    var sub by mutableStateOf(-1)
    var oldApp by mutableStateOf<String?>(null); private set
    val drafts = mutableStateMapOf<Long, String>()
    private val tick = MutableStateFlow(0)
    private val lane = Sms.lane.asCoroutineDispatcher()
    private var watching = false
    private var visible = false
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(self: Boolean) { tick.value++ } }

    init { viewModelScope.launch { tick.collectLatest { delay(100); load() } } }

    private fun can(p: String) = ContextCompat.checkSelfPermission(app, p) == PackageManager.PERMISSION_GRANTED

    fun resume() {
        visible = true
        isDefault = Sms.isDefault(app)
        if (can(Manifest.permission.READ_SMS) && !watching) {
            app.contentResolver.registerContentObserver(Uri.parse("content://mms-sms/"), true, observer)
            watching = true
        }
        val p = Sms.prefs(app)
        oldApp = p.getString("oldApp", null)?.takeIf { isDefault && !p.getBoolean("oldDone", false) }
        (screen as? Screen.Chat)?.let { Notify.openThread = it.thread }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { Sms.forgetPeople(); Sms.sims(app) }.let { s ->
                sims = s
                if (s.none { it.id == sub }) sub = Sms.defaultSub().takeIf { d -> s.any { it.id == d } } ?: s.firstOrNull()?.id ?: -1
            }
            withContext(lane) { Sms.retryWaitingMms(app) }
        }
        tick.value++
    }

    fun pause() { visible = false; Notify.openThread = -1 }
    fun oldAppDone() { Sms.prefs(app).edit().putBoolean("oldDone", true).apply(); oldApp = null }

    private suspend fun load() {
        if (!can(Manifest.permission.READ_SMS)) return
        try {
            val s = screen
            if (s is Screen.Chat) {
                val m = withContext(Dispatchers.IO) { if (visible) Sms.markRead(app, s.thread); Sms.messages(app, s.thread) }
                if (screen == s) msgs = m
            }
            convos = withContext(Dispatchers.IO) { Sms.conversations(app) }
        } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; Log.e(TAG, "load", e) }
    }

    fun go(s: Screen) {
        msgs = null
        screen = s
        Notify.openThread = if (s is Screen.Chat && visible) s.thread else -1
        tick.value++
    }

    fun chatWith(address: String, draft: String? = null) = viewModelScope.launch {
        try {
            val t = withContext(Dispatchers.IO) { Telephony.Threads.getOrCreateThreadId(app, address) }
            if (!draft.isNullOrBlank()) drafts[t] = draft
            go(Screen.Chat(t, address))
        } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; say("That number did not work") }
    }

    private fun say(s: String) = Toast.makeText(app, s, Toast.LENGTH_LONG).show()

    /** Runs a storage change in order with incoming texts, then refreshes. */
    fun act(done: String? = null, f: (Context) -> Unit) = viewModelScope.launch {
        try { withContext(lane) { f(app) }; if (done != null) say(done) }
        catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; Log.e(TAG, "act", e); say("That did not work. Make sure TEXTEE is your default texting app.") }
        tick.value++
    }

    override fun onCleared() { if (watching) app.contentResolver.unregisterContentObserver(observer) }
}

class MainActivity : ComponentActivity() {
    private val vm by viewModels<Vm>()
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.resume() }
    private val role = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.resume(); askPermissions() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val bar = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bar, bar)
        if (state == null) handle(intent)
        if (vm.isDefault) askPermissions()
        setContent {
            TexteeTheme {
                BackHandler(vm.isDefault && vm.screen != Screen.Inbox) { vm.go(Screen.Inbox) }
                if (!vm.isDefault) SetupScreen(
                    onDefault = { try { role.launch(Sms.askDefault(this)) } catch (e: Exception) { startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } },
                    onAppInfo = { appInfo(packageName) }
                ) else when (val s = vm.screen) {
                    Screen.Inbox -> InboxScreen(vm) { appInfo(it) }
                    Screen.New -> NewScreen(vm)
                    is Screen.Chat -> ChatScreen(vm, s)
                }
            }
        }
    }

    private fun appInfo(pkg: String) = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)))

    private fun askPermissions() {
        if (!Sms.isDefault(this)) return
        val want = mutableListOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_CONTACTS, Manifest.permission.READ_PHONE_STATE)
        if (Build.VERSION.SDK_INT >= 33) want += Manifest.permission.POST_NOTIFICATIONS
        val need = want.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (need.isNotEmpty()) permissions.launch(need.toTypedArray())
    }

    private fun handle(i: Intent?) {
        if (i == null) return
        when (i.action) {
            "open" -> i.getLongExtra("thread", -1).takeIf { it >= 0 }?.let { vm.go(Screen.Chat(it, i.getStringExtra("address") ?: "")) }
            Intent.ACTION_SENDTO, Intent.ACTION_SEND -> {
                val part = i.data?.schemeSpecificPart ?: return
                val to = part.substringBefore('?').trim()
                val body = i.getStringExtra("sms_body") ?: i.getStringExtra(Intent.EXTRA_TEXT)
                    ?: part.substringAfter('?', "").split('&').firstOrNull { it.startsWith("body=") }?.removePrefix("body=")
                if (to.isNotEmpty()) vm.chatWith(to, body) else vm.go(Screen.New)
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handle(intent) }
    override fun onResume() { super.onResume(); vm.resume() }
    override fun onPause() { super.onPause(); vm.pause() }
}
