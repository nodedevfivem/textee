package com.nodedev.textee

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

fun copyText(c: Context, s: String) = c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Text", s))

@Composable
fun SetupScreen(onDefault: () -> Unit, onAppInfo: () -> Unit) {
    var help by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp, 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Image(painterResource(R.drawable.logo), "TEXTEE by NODE Development", Modifier.size(270.dp).align(Alignment.CenterHorizontally))
        Text("Make TEXTEE your texting app", fontSize = 28.sp, lineHeight = 33.sp, fontWeight = FontWeight.ExtraBold)
        Text("New texts will arrive here instead of your old app. Your old messages come with you, and you can switch back at any time.", fontSize = 16.sp, lineHeight = 24.sp)
        Text("Using Google Messages? Turn off RCS chats there first, so you don't miss any.", fontSize = 16.sp, lineHeight = 24.sp, color = Soft)
        Spacer(Modifier.height(4.dp))
        NeonButton("Set as default") { help = true; onDefault() }
        if (help) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Panel).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Did Android say no?", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Android is strict with apps from outside the Play Store. Open App info, tap the three dots at the top right, choose Allow restricted settings, then come back and try again.", fontSize = 15.sp, lineHeight = 22.sp, color = Soft)
            TextButton(onAppInfo) { Text("Open App info", color = Mint, fontWeight = FontWeight.Bold) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun InboxScreen(vm: Vm, openInfo: (String) -> Unit) {
    val c = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(Tab.PERSONAL) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var q by rememberSaveable { mutableStateOf("") }
    var menuFor by remember { mutableStateOf<Convo?>(null) }
    var deleting by remember { mutableStateOf<Convo?>(null) }
    val all = vm.convos
    val hits by produceState<Set<Long>>(emptySet(), q, all) {
        value = if (q.length < 2) emptySet() else { delay(200); withContext(Dispatchers.IO) { Sms.search(c, q) } }
    }
    val shown = remember(all, tab, searching, q, hits) {
        all.orEmpty().filter {
            if (searching && q.isNotBlank()) it.title.contains(q, true) || it.address.contains(q) || it.snippet.contains(q, true) || it.thread in hits
            else it.tab == tab
        }
    }
    Box(Modifier.fillMaxSize().statusBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(16.dp, 14.dp, 12.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (searching) {
                    RoundIcon(R.drawable.ic_back, "Close search") { searching = false; q = "" }
                    Field(q, { q = it }, "Search messages", Modifier.weight(1f))
                } else {
                    Image(painterResource(R.drawable.mark), null, Modifier.size(44.dp))
                    Text("TEXTEE", Modifier.padding(start = 10.dp).weight(1f), fontSize = 28.sp, fontWeight = FontWeight.Black)
                    RoundIcon(R.drawable.ic_search, "Search messages", bg = Raised) { searching = true }
                }
            }
            if (!searching) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 12.dp), Arrangement.spacedBy(4.dp)) {
                Tab.entries.forEach { t ->
                    val n = all.orEmpty().filter { it.tab == t }.count { it.unread > 0 }
                    val on = t == tab
                    Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).then(if (on) Modifier.background(Neon) else Modifier).clickable { tab = t }.padding(14.dp, 11.dp), Alignment.Center) {
                        Text(if (n > 0) "${t.label} $n" else t.label, color = if (on) OnNeon else Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                }
            }
            Column(Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Panel)) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 120.dp)) {
                    vm.oldApp?.let { old ->
                        item {
                            Column(Modifier.padding(14.dp, 8.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Raised).padding(16.dp, 14.dp, 16.dp, 4.dp)) {
                                Text("Keep your old app empty", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text("New texts now come here. To stop the old app from showing them if you open it, tap Disable, or turn off its SMS permission.", Modifier.padding(top = 4.dp), color = Soft, fontSize = 15.sp, lineHeight = 21.sp)
                                Row { TextButton({ openInfo(old) }) { Text("Open its settings", color = Mint, fontWeight = FontWeight.Bold) }; TextButton({ vm.oldAppDone() }) { Text("Done", color = Ink) } }
                            }
                        }
                    }
                    items(shown, key = { it.thread }) { m ->
                        Box {
                            Row(Modifier.fillMaxWidth().combinedClickable(onLongClick = { menuFor = m }) { vm.go(Screen.Chat(m.thread, m.address)) }.padding(20.dp, 11.dp), verticalAlignment = Alignment.CenterVertically) {
                                Face(m.title, Classify.key(m.address), m.person?.photo)
                                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(m.title, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(listTime(m.date), color = if (m.unread > 0) Mint else Soft, fontSize = 13.sp)
                                    }
                                    Text(if (m.failed) "Not sent: ${m.snippet}" else if (m.outgoing) "You: ${m.snippet}" else m.snippet, Modifier.padding(top = 2.dp),
                                        color = if (m.failed) MaterialTheme.colorScheme.error else if (m.unread > 0) Ink else Soft,
                                        fontWeight = if (m.unread > 0) FontWeight.SemiBold else FontWeight.Normal, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (m.tab == Tab.OTP && m.code != null) {
                                    var copied by remember(m.code) { mutableStateOf(false) }
                                    Box(Modifier.padding(start = 12.dp).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(Neon).clickable { copyText(c, m.code); copied = true; vm.act { Sms.markRead(it, m.thread) } }.padding(14.dp, 11.dp), Alignment.Center) {
                                        Text(if (copied) "Copied" else "Copy", color = OnNeon, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    }
                                }
                            }
                            DropdownMenu(menuFor == m, { menuFor = null }) { ConvoMenu(vm, m.thread, m.address, m.tab == Tab.SPAM, { menuFor = null }) { deleting = m } }
                        }
                    }
                    item {
                        Text(
                            when {
                                all == null -> "Loading your messages…"
                                searching && q.isNotBlank() && shown.isEmpty() -> "Nothing found for \"$q\""
                                searching -> ""
                                tab == Tab.PERSONAL && shown.isEmpty() -> "Texts from people will appear here. Tap + to write one."
                                tab == Tab.PERSONAL -> "People you know and ordinary numbers. Everything else has its own tab."
                                tab == Tab.OTP -> "Your one-time codes. Never share a code with anyone who asks for it."
                                tab == Tab.BANKS -> "Texts from banks and e-wallets."
                                tab == Tab.PROMOS -> "Promos arrive without a sound."
                                else -> "Spam makes no sound and nothing here is deleted. If a real text lands here, hold it and tap Not spam."
                            }, Modifier.padding(20.dp, 14.dp), color = Soft, fontSize = 14.sp, lineHeight = 20.sp)
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(20.dp).size(64.dp).clip(RoundedCornerShape(32.dp, 32.dp, 8.dp, 32.dp)).background(Neon).clickable(onClickLabel = "Write a new message") { vm.go(Screen.New) }, Alignment.Center) {
            Icon(painterResource(R.drawable.ic_plus), "Write a new message", tint = OnNeon, modifier = Modifier.size(28.dp))
        }
    }
    deleting?.let { d -> ConfirmDelete(d.title, { deleting = null }) { vm.act { Sms.deleteThread(it, d.thread) } } }
}

@Composable
fun ConvoMenu(vm: Vm, thread: Long, address: String, spam: Boolean, close: () -> Unit, delete: () -> Unit) {
    if (spam) DropdownMenuItem({ Text("Not spam") }, { close(); vm.act("Moved out of Spam") { Sms.setSpam(it, address, false) } })
    else DropdownMenuItem({ Text("Move to Spam") }, { close(); vm.act("Moved to Spam") { Sms.setSpam(it, address, true) } })
    DropdownMenuItem({ Text("Mark as read") }, { close(); vm.act { Sms.markRead(it, thread) } })
    DropdownMenuItem({ Text("Block") }, { close(); vm.act("Blocked") { Sms.block(it, address) } })
    DropdownMenuItem({ Text("Delete chat") }, { close(); delete() })
}

@Composable
fun ConfirmDelete(name: String, close: () -> Unit, yes: () -> Unit) = AlertDialog(
    onDismissRequest = close,
    title = { Text("Delete chat with $name?") },
    text = { Text("All messages in this chat will be removed from your phone. This can't be undone.") },
    confirmButton = { TextButton({ close(); yes() }) { Text("Delete", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold) } },
    dismissButton = { TextButton(close) { Text("Keep", color = Ink) } }
)

@Composable
fun Field(value: String, change: (String) -> Unit, hint: String, modifier: Modifier = Modifier, lines: Int = 1, go: (() -> Unit)? = null) =
    BasicTextField(value, change, modifier, textStyle = TextStyle(color = Ink, fontSize = 16.sp, lineHeight = 22.sp), cursorBrush = SolidColor(Mint), maxLines = lines, singleLine = lines == 1,
        keyboardOptions = if (go != null) KeyboardOptions(imeAction = ImeAction.Go) else KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
        keyboardActions = KeyboardActions(onGo = { go?.invoke() }),
        decorationBox = { inner ->
            Box(Modifier.clip(RoundedCornerShape(25.dp)).background(Raised).heightIn(min = 50.dp).padding(18.dp, 13.dp), Alignment.CenterStart) {
                if (value.isEmpty()) Text(hint, color = Soft, fontSize = 16.sp)
                inner()
            }
        })

@Composable
fun NewScreen(vm: Vm) {
    val c = LocalContext.current
    var q by rememberSaveable { mutableStateOf("") }
    val found by produceState(emptyList<Pair<String, String>>(), q) { delay(120); value = withContext(Dispatchers.IO) { Sms.findPeople(c, q.trim()) } }
    val number = q.filter { it.isDigit() || it == '+' }
    val isNumber = number.count { it.isDigit() } >= 3 && q.none { it.isLetter() }
    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        Row(Modifier.padding(8.dp, 14.dp, 16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(R.drawable.ic_back, "Back to inbox") { vm.go(Screen.Inbox) }
            Text("New message", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
        }
        Field(q, { q = it }, "Name or number", Modifier.fillMaxWidth().padding(16.dp, 4.dp), go = { if (isNumber) vm.chatWith(number) else found.singleOrNull()?.let { vm.chatWith(it.second) } })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
            if (isNumber) item { PersonRow("Text $number", "", "#") { vm.chatWith(number) } }
            items(found) { (name, num) -> PersonRow(name, num, num) { vm.chatWith(num) } }
            if (found.isEmpty() && !isNumber) item { Text(if (q.isBlank()) "Type a name or a number." else "No contact with that name. You can type a number instead.", Modifier.padding(20.dp), color = Soft) }
        }
    }
}

@Composable
private fun PersonRow(name: String, sub: String, key: String, click: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = click).padding(20.dp, 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Face(name, Classify.key(key), null, 46.dp)
        Column(Modifier.padding(start = 14.dp)) {
            Text(name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            if (sub.isNotEmpty()) Text(sub, color = Soft, fontSize = 14.sp)
        }
    }
